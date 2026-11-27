package com.javaee.agentservice.context;

import com.javaee.agentservice.session.SessionManager;
import com.javaee.agentservice.session.SessionMessage;
import com.javaee.agentservice.session.SessionSummary;
import com.javaee.agentservice.session.SessionSummaryMapper;
import com.javaee.agentservice.session.ToolCall;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.javaee.agentservice.model.AgentState;
import com.javaee.agentservice.model.StopException;
import com.javaee.agentservice.model.StopReason;
import com.javaee.agentservice.tool.AgentToolRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Assembles the message chain one model call is given.
 *
 * <p>Storage is one table; layering happens here. Which messages a call should
 * see is a policy re-decided every turn, so it is derived from the shape of the
 * rows rather than from a flag written when they were stored.</p>
 *
 * <p>Nothing is ever removed, only emptied: a tool call keeps its matching
 * response, in order, with the same id, because the protocol requires it. What
 * a response loses is its {@code data} — never the envelope, which says which
 * tool ran and whether it worked.</p>
 *
 * <p>A result is emptied once the user has been away since: the history has a
 * gap wide enough to say they stopped, and the result is on the far side of the
 * last one. Times come off the rows, never the clock at assembly — each round
 * has to rebuild the chain the previous round sent, or the prefix the provider
 * cached is lost. A session worked
 * straight through empties nothing; size is {@link AutoCompactor}'s job.</p>
 *
 * <p>Prior conversation arrives as real turns rather than as a transcript
 * rendered into one message. What nobody said — the run's workspace and what the
 * user has been remembered to prefer — is pasted verbatim from the run's frozen
 * configuration and never computed here: a run that edits its own document, or
 * remembers something mid-session, would otherwise rewrite the head of its own
 * chain and lose the prefix the provider had cached.</p>
 */
@Component
public class ContextManager {

    private static final Logger log = LoggerFactory.getLogger(ContextManager.class);

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private SessionManager sessionManager;

    @Autowired
    private SessionSummaryMapper summaryMapper;

    @Autowired
    private AutoCompactor autoCompactor;

    @Autowired
    private AgentToolRegistry toolRegistry;

    @Autowired
    private PromptEngineeringService promptEngineeringService;

    @Value("${ai.agent.context-window-tokens:1000000}")
    private long contextWindowTokens = 1_000_000L;

    @Value("${ai.agent.auto-compact-at-ratio:0.9}")
    private double autoCompactAtRatio = 0.9;

    @Value("${ai.agent.chars-per-token:1.5}")
    private double charsPerToken = 1.5;

    /** Recent results stay whole whatever their size, so a run still paging
     * through one document never loses the front of it. */
    @Value("${ai.agent.microcompact-keep-recent-results:10}")
    private int keepRecentResults = 10;

    /** How long after a run ends its evidence becomes disposable. Measured
     * between two recorded times, never against the clock at assembly. */
    @Value("${ai.agent.microcompact-after-ms:86400000}")
    private long microcompactAfterMs = 86_400_000L;

    private static final String CLEARED = "[旧的工具结果已清理，需要时重新调用]";

    /**
     * 第 1 步准备好的上下文：这一轮发给模型的消息链和工具。
     *
     * @param wrapUp 预算已经用完：这一轮不给工具，只让模型用已有的内容收尾
     */
    public record Context(List<ChatMessage> messages,
                          List<ModelToolDefinition> tools,
                          boolean wrapUp) {
    }

    /**
     * 第 1 步：准备这一轮发给模型的上下文。
     *
     * <p>每轮都从会话记录重建消息链。链超过窗口的一定比例，就把当前任务之前的轮次
     * 折成摘要再重建；折不动了，这次运行只能结束。</p>
     *
     * <p>预算用完的那一轮不给工具，并在链尾说明原因：系统提示词里承诺过的工具突然不见，
     * 模型会当成故障。</p>
     *
     * @throws StopException 折成摘要之后还是放不进窗口
     */
    public Context prepare(AgentState state) {
        List<ChatMessage> messages = buildMessages(state);
        // Measured on the chain about to be sent, which is the only moment its
        // size is known. A run's cumulative spend says nothing about whether
        // this one request fits.
        if (estimateTokens(messages) > contextWindowTokens * autoCompactAtRatio) {
            if (!autoCompactor.compact(state)) {
                throw new StopException(StopReason.CONTEXT_EXHAUSTED,
                        "chain does not fit the context window: " + state.getTaskId());
            }
            messages = buildMessages(state);
        }
        if (state.budgetExhausted()) {
            messages.add(new UserMessage(promptEngineeringService.budgetExhaustedInstruction()));
            return new Context(messages, List.of(), true);
        }
        return new Context(messages,
                toolRegistry.modelTools(state.getConfig().availableTools()), false);
    }

    /**
     * About how many tokens this chain will cost to send.
     *
     * <p>Counted from characters rather than tokenised. A tokeniser would be
     * exact for one model's vocabulary and wrong for the next, and the number is
     * used to decide whether to fold — where being early is cheap and being late
     * is a rejected request. So the divisor is deliberately low: it overstates,
     * which errs towards folding sooner.</p>
     */
    public long estimateTokens(List<ChatMessage> messages) {
        long chars = 0;
        for (ChatMessage message : messages) {
            chars += message.content().length();
            if (message instanceof AssistantMessage assistant) {
                chars += assistant.reasoning().length();
                for (AssistantMessage.ToolCall call : assistant.toolCalls()) {
                    chars += call.name().length()
                            + (call.arguments() == null ? 0 : call.arguments().length());
                }
            }
        }
        return (long) Math.ceil(chars / Math.max(0.5, charsPerToken));
    }

    /**
     * Builds the chain for the next model call of {@code state}.
     *
     * <p>The system prompt is prepended from the run's frozen configuration; it
     * is not stored with the messages, so changing it never rewrites history and
     * a session of several tasks still has one system turn.</p>
     *
     * <p>The read starts where the summary stops. What a fold covers is never
     * fetched and then skipped — the summary stands in for it.</p>
     */
    public List<ChatMessage> buildMessages(AgentState state) {
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(new SystemMessage(state.getConfig().systemPrompt()));

        SessionSummary summary = summaryMapper.selectById(state.getSessionId());
        if (summary != null) {
            messages.add(new UserMessage(summary.getSummaryText()));
        }

        List<SessionMessage> history = sessionManager.getHistoryFrom(
                state.getSessionId(),
                summary == null ? null : summary.getCoveredTo() + 1);

        String currentTaskId = state.getTaskId();
        LocalDateTime resumedAt = resumedAfterBreak(history);
        Set<Long> emptied = resumedAt == null
                ? Set.of()
                : microcompact(history, currentTaskId, resumedAt);

        String memory = state.getConfig().memoryBlock();
        String workspace = state.getConfig().workspaceBlock();

        Set<String> declaredCalls = new HashSet<>();
        boolean attached = false;

        for (SessionMessage message : history) {
            boolean current = currentTaskId.equals(message.getTaskId());

            switch (message.getRole()) {
                case "user" -> {
                    String content = message.getContent() == null ? "" : message.getContent();
                    if (current && !attached) {
                        content = workspace
                                + (memory.isEmpty() ? "" : "\n\n" + memory)
                                + "\n\n<user_request>\n" + content + "\n</user_request>";
                        attached = true;
                    }
                    messages.add(new UserMessage(content));
                }
                case "assistant" -> {
                    List<AssistantMessage.ToolCall> calls = new ArrayList<>();
                    List<ToolCall> stored = message.getToolCalls();
                    if (stored != null) {
                        for (ToolCall call : stored) {
                            declaredCalls.add(call.id());
                            calls.add(new AssistantMessage.ToolCall(
                                    call.id(), call.name(), call.arguments()));
                        }
                    }
                    if (calls.isEmpty()
                            && (message.getContent() == null || message.getContent().isBlank())) {
                        continue;
                    }
                    messages.add(new AssistantMessage(message.getContent(), message.getReasoning(), calls));
                }
                case "tool" -> {
                    // 认领它的调用不在链上：两个任务在同一个会话里交替写入，调用那条
                    // 已经折进了摘要。协议不收没有调用的结果，丢掉它。
                    if (!declaredCalls.contains(message.getToolCallId())) {
                        log.warn("Dropping orphan tool response {} in session {}",
                                message.getToolCallId(), state.getSessionId());
                        continue;
                    }
                    String content = emptied.contains(message.getId())
                            ? withoutBody(message.getContent())
                            : message.getContent();
                    messages.add(new ToolMessage(message.getToolCallId(), content));
                }
                default -> throw new IllegalStateException(
                        "Unsupported history role: " + message.getRole());
            }
        }
        return messages;
    }

    /** 用户最后一次久别之后第一条记录的时刻；一次都没断过返回 null。 */
    private LocalDateTime resumedAfterBreak(List<SessionMessage> history) {
        LocalDateTime resumedAt = null;
        LocalDateTime previous = null;
        for (SessionMessage message : history) {
            LocalDateTime at = message.getCreateTime();
            if (at == null) {
                continue;
            }
            if (previous != null
                    && Duration.between(previous, at).toMillis() > microcompactAfterMs) {
                resumedAt = at;
            }
            previous = at;
        }
        return resumedAt;
    }

    /** {@code resumedAt} 之前的工具结果只留信封，最后 N 条除外。 */
    private Set<Long> microcompact(List<SessionMessage> history,
                                       String currentTaskId,
                                       LocalDateTime resumedAt) {
        List<SessionMessage> responses = history.stream()
                .filter(message -> "tool".equals(message.getRole()))
                .toList();

        Set<Long> emptiable = new HashSet<>();
        for (int i = 0; i < responses.size() - keepRecentResults; i++) {
            SessionMessage message = responses.get(i);
            if (currentTaskId.equals(message.getTaskId())
                    // 用户原话不能重放，重跑等于再问一次用户。
                    || "ask_user".equals(message.getToolName())
                    || message.getContent() == null
                    || message.getCreateTime() == null
                    || !message.getCreateTime().isBefore(resumedAt)) {
                continue;
            }
            emptiable.add(message.getId());
        }
        return emptiable;
    }

    /**
     * The same payload with its bulky fields cut short.
     *
     * <p>Which field holds the bulk is a per-tool question, so it is not asked:
     * anything under {@code data} long enough to be worth cutting is cut,
     * whatever it is called, and everything else — the ids, offsets and flags a
     * re-read needs — is short and stays.</p>
     */
    private String withoutBody(String payload) {
        try {
            ObjectNode root = (ObjectNode) objectMapper.readTree(payload);
            root.put("data", CLEARED);
            return objectMapper.writeValueAsString(root);
        } catch (Exception e) {
            return payload;
        }
    }

    /**
     * Tool calls of the last assistant turn that have no tool response yet.
     *
     * <p>Read off the chain rather than stored. The chain already says it: the
     * model's turn is not done until every call it made has a response, so a
     * stored copy could only disagree with it.</p>
     *
     * <p>Walks back from the end and stops at that turn, since everything after
     * it is its own responses. Earlier history is never touched.</p>
     */
    public List<AssistantMessage.ToolCall> pendingToolCalls(List<ChatMessage> messages) {
        Set<String> answered = new HashSet<>();
        for (int i = messages.size() - 1; i >= 0; i--) {
            ChatMessage message = messages.get(i);
            if (message instanceof ToolMessage response) {
                answered.add(response.toolCallId());
            } else if (message instanceof AssistantMessage assistant
                    && assistant.hasToolCalls()) {
                return assistant.toolCalls().stream()
                        .filter(call -> !answered.contains(call.id()))
                        .toList();
            }
        }
        return List.of();
    }

}
