package com.javaee.agentservice.context;

import com.javaee.agentservice.session.SessionManager;
import com.javaee.agentservice.session.SessionMessage;
import com.javaee.agentservice.session.SessionSummary;
import com.javaee.agentservice.session.SessionSummaryMapper;
import com.javaee.agentservice.session.ToolCall;
import com.javaee.agentservice.model.AgentState;
import com.javaee.agentservice.model.StopException;
import com.javaee.agentservice.model.StopReason;
import com.javaee.agentservice.prompt.PromptEngineeringService;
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
 * <p>The session's messages are stored as the model is sent them: compaction
 * rewrites the rows ({@link MicroCompactor}) or folds them into a summary
 * ({@link AutoCompactor}), so assembly is a plain read. Between two compactions
 * every round reads the same chain, and the prefix the provider cached holds.</p>
 *
 * <p>Prior conversation arrives as real turns rather than as a transcript
 * rendered into one message. The system prompt, with the task's workspace and
 * memory at its end, comes verbatim from the run's frozen configuration and is
 * never computed here: a run that edits its own document, or remembers
 * something mid-session, would otherwise rewrite the head of its own chain and
 * lose the prefix the provider had cached.</p>
 */
@Component
public class ContextManager {

    private static final Logger log = LoggerFactory.getLogger(ContextManager.class);

    @Autowired
    private SessionManager sessionManager;

    @Autowired
    private SessionSummaryMapper summaryMapper;

    @Autowired
    private MicroCompactor microCompactor;

    @Autowired
    private AutoCompactor autoCompactor;

    @Autowired
    private AgentToolRegistry toolRegistry;

    @Autowired
    private PromptEngineeringService promptEngineeringService;

    @Value("${ai.agent.context-window-tokens:1000000}")
    private long contextWindowTokens = 1_000_000L;

    @Value("${ai.agent.chars-per-token:1.5}")
    private double charsPerToken = 1.5;

    /** 链到窗口的这个比例就压缩 */
    @Value("${ai.agent.compact-at-ratio}")
    private double compactAtRatio;

    /** 小压缩要压到这个比例以下，压不到就接着大压缩 */
    @Value("${ai.agent.compact-target-ratio}")
    private double compactTargetRatio;

    /** 用户离开这么久再回来，新任务开始时先做一次小压缩 */
    @Value("${ai.agent.offload-after-ms}")
    private long offloadAfterMs;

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
     * <p>压缩只在两种时候做：用户离开一段时间后回来的第一轮，这时前缀缓存早就冷了；链涨到
     * 窗口的 {@code compactAtRatio}，不压就快放不下了。其余时候不动消息，前缀缓存才稳定。</p>
     *
     * <p>预算用完的那一轮不给工具，并在链尾说明原因：系统提示词里承诺过的工具突然不见，
     * 模型会当成故障。</p>
     *
     * @throws StopException 压缩之后还是放不进窗口
     */
    public Context prepare(AgentState state) {
        if (state.getBudget().iterationsUsed() == 0) {
            LocalDateTime lastSeen = sessionManager.lastMessageTimeBefore(state.getSessionId(), state.getTaskId());
            if (lastSeen != null && Duration.between(lastSeen, LocalDateTime.now()).toMillis() > offloadAfterMs) {
                microCompactor.compact(state);
            }
        }

        List<ChatMessage> messages = buildMessages(state);
        // Measured on the chain about to be sent, which is the only moment its
        // size is known. A run's cumulative spend says nothing about whether
        // this one request fits.
        if (estimateTokens(messages) > contextWindowTokens * compactAtRatio) {
            microCompactor.compact(state);
            messages = buildMessages(state);
            // 小压缩要留出余量：刚好压到线下一点，下一轮又会超，每轮改写消息、缓存每轮失效
            if (estimateTokens(messages) > contextWindowTokens * compactTargetRatio && autoCompactor.compact(state)) {
                messages = buildMessages(state);
            }
            if (estimateTokens(messages) > contextWindowTokens) {
                throw new StopException(StopReason.CONTEXT_EXHAUSTED,
                        "chain does not fit the context window: " + state.getTaskId());
            }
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
     * <p>The read starts where the summary stops. What a fold covers stays in
     * the table for the chat history, but is never sent — the summary stands in
     * for it.</p>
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

        Set<String> declaredCalls = new HashSet<>();
        for (SessionMessage message : history) {
            switch (message.getRole()) {
                case "user" -> messages.add(new UserMessage(
                        message.getContent() == null ? "" : message.getContent()));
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
                    messages.add(new ToolMessage(message.getToolCallId(), message.getContent()));
                }
                default -> throw new IllegalStateException(
                        "Unsupported history role: " + message.getRole());
            }
        }
        return messages;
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
