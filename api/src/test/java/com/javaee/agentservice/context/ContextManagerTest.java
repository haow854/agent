package com.javaee.agentservice.context;

import com.javaee.agentservice.model.AgentState;
import com.javaee.agentservice.model.StopException;
import com.javaee.agentservice.prompt.PromptEngineeringService;
import com.javaee.agentservice.session.SessionManager;
import com.javaee.agentservice.session.SessionMessage;
import com.javaee.agentservice.session.SessionSummary;
import com.javaee.agentservice.session.SessionSummaryMapper;
import com.javaee.agentservice.session.ToolCall;
import com.javaee.agentservice.tool.AgentToolRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ContextManagerTest {

    private static final LocalDateTime T0 = LocalDateTime.of(2026, 1, 1, 9, 0);

    private ContextManager contextManager;
    private SessionManager sessionManager;
    private SessionSummaryMapper summaryMapper;
    private MicroCompactor microCompactor;
    private AutoCompactor autoCompactor;

    @BeforeEach
    void setUp() {
        contextManager = new ContextManager();
        sessionManager = mock(SessionManager.class);
        summaryMapper = mock(SessionSummaryMapper.class);
        microCompactor = mock(MicroCompactor.class);
        autoCompactor = mock(AutoCompactor.class);

        ReflectionTestUtils.setField(contextManager, "sessionManager", sessionManager);
        ReflectionTestUtils.setField(contextManager, "summaryMapper", summaryMapper);
        ReflectionTestUtils.setField(contextManager, "microCompactor", microCompactor);
        ReflectionTestUtils.setField(contextManager, "autoCompactor", autoCompactor);
        ReflectionTestUtils.setField(contextManager, "toolRegistry", mock(AgentToolRegistry.class));
        ReflectionTestUtils.setField(contextManager, "promptEngineeringService", new PromptEngineeringService());
        ReflectionTestUtils.setField(contextManager, "charsPerToken", 1.0);
        ReflectionTestUtils.setField(contextManager, "compactAtRatio", 0.9);
        ReflectionTestUtils.setField(contextManager, "compactTargetRatio", 0.8);
        ReflectionTestUtils.setField(contextManager, "offloadAfterMs", Duration.ofDays(1).toMillis());
    }

    // ---- 拼消息数组：表里存的就是发给模型的，读出来直接用 ----

    /**
     * An earlier run's tool traffic stays on the chain. It used to be dropped
     * whole, which meant every new task started blind: what the last one read
     * had to be read again to be used.
     */
    @Test
    void keepsEarlierRunsToolTrafficRatherThanReducingThemToQuestionAndAnswer() {
        history(
                user(1, "task-1", "总结这个文档"),
                assistant(2, "task-1", "", call("call-a", "document_read")),
                toolResult(3, "task-1", "call-a", "{\"ok\":1}"),
                assistant(4, "task-1", "总结如下"),
                user(5, "task-2", "再润色一下"),
                assistant(6, "task-2", "", call("call-b", "text_analyze")),
                toolResult(7, "task-2", "call-b", "{\"ok\":2}")
        );

        List<ChatMessage> messages = contextManager.buildMessages(state("task-2"));

        assertThat(messages).hasSize(8);
        assertThat(messages.get(0)).isInstanceOf(SystemMessage.class);
        assertThat(messages.get(1).content()).isEqualTo("总结这个文档");
        assertThat(((AssistantMessage) messages.get(2)).toolCalls())
                .extracting(AssistantMessage.ToolCall::id).containsExactly("call-a");
        assertThat(messages.get(3)).isInstanceOf(ToolMessage.class);
        assertThat(messages.get(4).content()).isEqualTo("总结如下");
        assertThat(messages.get(5).content()).isEqualTo("再润色一下");
        assertThat(((AssistantMessage) messages.get(6)).toolCalls())
                .extracting(AssistantMessage.ToolCall::id).containsExactly("call-b");
        assertThat(messages.get(7)).isInstanceOf(ToolMessage.class);
    }

    /** 小压缩过的结果发的是压缩后的内容，存档的原文不发。 */
    @Test
    void sendsACompactedResultAsCompacted() {
        SessionMessage result = toolResult(3, "task-1", "call-a", "{\"data\":{\"archived\":\"call-a\"}}");
        result.setArchivedContent("{\"data\":{\"markdown\":\"原文\"}}");
        history(user(1, "task-1", "问题"), assistant(2, "task-1", "", call("call-a", "document_read")), result);

        assertThat(contextManager.buildMessages(state("task-1")))
                .filteredOn(ToolMessage.class::isInstance)
                .singleElement()
                .satisfies(message -> assertThat(message.content()).isEqualTo("{\"data\":{\"archived\":\"call-a\"}}"));
    }

    /**
     * The fold stands in for the messages it covers rather than joining them.
     * What it covers is never read back: the summary's own bound is where the
     * query starts.
     */
    @Test
    void putsTheFoldInPlaceOfTheTurnsItCovers() {
        fold("以下是更早对话的摘要。用户问过 A。", 4L);
        history(
                user(1, "task-1", "问题 A"),
                assistant(4, "task-1", "回答 A"),
                user(5, "task-2", "问题 B")
        );

        List<ChatMessage> messages = contextManager.buildMessages(state("task-2"));

        assertThat(messages).extracting(ChatMessage::content)
                .anyMatch(content -> content.contains("用户问过 A"));
        assertThat(messages).extracting(ChatMessage::content)
                .noneMatch(content -> content.equals("问题 A"))
                .noneMatch(content -> content.equals("回答 A"));
    }

    @Test
    void systemPromptComesFromTheRunAndAppearsOnceHoweverManyTasksTheSessionHas() {
        history(
                user(1, "task-1", "第一个问题"),
                assistant(2, "task-1", "第一个回答"),
                user(3, "task-2", "第二个问题")
        );

        List<ChatMessage> messages = contextManager.buildMessages(state("task-2"));

        assertThat(messages).filteredOn(SystemMessage.class::isInstance)
                .singleElement()
                .satisfies(message ->
                        assertThat(message.content()).isEqualTo("frozen system prompt"));
    }

    /** 工作区和记忆在系统提示词里，用户消息原样发出，前后任务都一样。 */
    @Test
    void sendsUserMessagesAsStored() {
        history(
                user(1, "task-1", "旧问题"),
                assistant(2, "task-1", "旧回答"),
                user(3, "task-2", "新问题")
        );

        List<ChatMessage> messages = contextManager.buildMessages(state("task-2"));

        assertThat(messages.get(1).content()).isEqualTo("旧问题");
        assertThat(messages.get(3).content()).isEqualTo("新问题");
    }

    @Test
    void storedReasoningGoesBackWithItsAssistantMessage() {
        SessionMessage asked = assistant(2, "task-1", "", call("call-a", "document_read"));
        asked.setReasoning("先读一下文档");
        history(
                user(1, "task-1", "问题"),
                asked,
                toolResult(3, "task-1", "call-a", "{}")
        );

        List<ChatMessage> messages = contextManager.buildMessages(state("task-1"));

        assertThat(messages).filteredOn(AssistantMessage.class::isInstance)
                .singleElement()
                .satisfies(message -> assertThat(((AssistantMessage) message).reasoning())
                        .isEqualTo("先读一下文档"));
    }

    /**
     * A response whose call is not on the chain — folded into the summary while
     * another task in the session was still writing — is dropped: the protocol
     * rejects a tool response nothing asked for.
     */
    @Test
    void dropsAnOrphanToolResponseRatherThanBuildingAnInvalidChain() {
        history(
                user(1, "task-1", "问题"),
                toolResult(2, "task-1", "call-ghost", "{}")
        );

        List<ChatMessage> messages = contextManager.buildMessages(state("task-1"));

        assertThat(messages).noneMatch(ToolMessage.class::isInstance);
    }

    @Test
    void pendingCallsAreTheLastTurnsCallsThatNoResponseAnswered() {
        List<ChatMessage> messages = new ArrayList<>(List.of(
                new UserMessage("问题"),
                new AssistantMessage("", "", List.of(
                        new AssistantMessage.ToolCall("call-a", "t1", "{}"),
                        new AssistantMessage.ToolCall("call-b", "t2", "{}"),
                        new AssistantMessage.ToolCall("call-c", "t3", "{}"))),
                new ToolMessage("call-a", "{}")
        ));

        assertThat(contextManager.pendingToolCalls(messages))
                .extracting(AssistantMessage.ToolCall::id)
                .containsExactly("call-b", "call-c");
    }

    @Test
    void aFullyAnsweredTurnLeavesNothingPending() {
        List<ChatMessage> messages = new ArrayList<>(List.of(
                new AssistantMessage("", "", List.of(
                        new AssistantMessage.ToolCall("call-a", "t1", "{}"))),
                new ToolMessage("call-a", "{}")
        ));

        assertThat(contextManager.pendingToolCalls(messages)).isEmpty();
    }

    // ---- 什么时候压缩 ----

    /** 用户离开超过一天再回来：前缀缓存早就冷了，新任务开始时先做一次小压缩。 */
    @Test
    void compactsOnceWhenTheUserComesBackAfterABreak() {
        history(user(1, "task-2", "回来了"));
        when(sessionManager.lastMessageTimeBefore("session-1", "task-2"))
                .thenReturn(LocalDateTime.now().minusDays(2));

        contextManager.prepare(state("task-2"));

        verify(microCompactor).compact(any());
        verify(autoCompactor, never()).compact(any());
    }

    /** 连着干活、链也没满：不动消息，前缀缓存才稳定。 */
    @Test
    void leavesTheChainAloneOtherwise() {
        history(user(1, "task-2", "接着改"));
        when(sessionManager.lastMessageTimeBefore("session-1", "task-2"))
                .thenReturn(LocalDateTime.now().minusMinutes(10));

        contextManager.prepare(state("task-2"));

        verify(microCompactor, never()).compact(any());
        verify(autoCompactor, never()).compact(any());
    }

    /** 到了窗口的 90% 先小压缩；压到 80% 以下就够了，不再大压缩。 */
    @Test
    void compactsSmallFirstAndStopsThereWhenThatLeavesRoom() {
        // 系统提示词 20 字，加上用户消息 80 字：100 token，窗口 110 的 90% 是 99
        history(user(1, "task-1", "长".repeat(80)));
        window(110);
        doAnswer(invocation -> {
            history(user(1, "task-1", "短"));
            return null;
        }).when(microCompactor).compact(any());

        contextManager.prepare(state("task-1"));

        verify(microCompactor).compact(any());
        verify(autoCompactor, never()).compact(any());
    }

    /**
     * 小压缩之后还超过 80%，接着大压缩：小压缩要留出余量，不然下一轮又会超、每轮改写消息。
     * 大压缩没有可折的、但还放得下，就照常往下跑。
     */
    @Test
    void foldsWhenSmallCompactionLeavesTooLittleRoomAndCarriesOnIfItStillFits() {
        history(user(1, "task-1", "长".repeat(80)));
        window(110);

        contextManager.prepare(state("task-1"));

        var order = inOrder(microCompactor, autoCompactor);
        order.verify(microCompactor).compact(any());
        order.verify(autoCompactor).compact(any());
    }

    /** 两种压缩都做了还放不下，这次运行只能结束。 */
    @Test
    void endsTheRunWhenTheChainStillDoesNotFit() {
        history(user(1, "task-1", "长".repeat(200)));
        window(110);

        assertThatThrownBy(() -> contextManager.prepare(state("task-1")))
                .isInstanceOf(StopException.class);
    }

    private void window(long tokens) {
        ReflectionTestUtils.setField(contextManager, "contextWindowTokens", tokens);
    }

    private void fold(String text, long coveredTo) {
        SessionSummary summary = new SessionSummary();
        summary.setSessionId("session-1");
        summary.setSummaryText(text);
        summary.setCoveredTo(coveredTo);
        when(summaryMapper.selectById("session-1")).thenReturn(summary);
    }

    /** Honours the lower bound the way the query does. */
    private void history(SessionMessage... rows) {
        List<SessionMessage> all = List.of(rows);
        when(sessionManager.getHistoryFrom(eq("session-1"), any()))
                .thenAnswer(call -> {
                    Long from = call.getArgument(1);
                    return from == null
                            ? all
                            : all.stream().filter(row -> row.getId() >= from).toList();
                });
    }

    private SessionMessage user(long id, String taskId, String content) {
        SessionMessage message = row(id, taskId, "user");
        message.setContent(content);
        return message;
    }

    private SessionMessage assistant(long id, String taskId, String content,
                                     ToolCall... calls) {
        SessionMessage message = row(id, taskId, "assistant");
        message.setContent(content);
        message.setToolCalls(calls.length == 0 ? null : List.of(calls));
        return message;
    }

    private SessionMessage toolResult(long id, String taskId, String toolCallId, String content) {
        SessionMessage message = row(id, taskId, "tool");
        message.setToolCallId(toolCallId);
        message.setContent(content);
        return message;
    }

    private SessionMessage row(long id, String taskId, String role) {
        SessionMessage message = new SessionMessage();
        message.setId(id);
        message.setSessionId("session-1");
        message.setTaskId(taskId);
        message.setRole(role);
        message.setCreateTime(T0.plusSeconds(id));
        return message;
    }

    private ToolCall call(String id, String name) {
        return new ToolCall(id, "function", name, "{}");
    }

    private AgentState state(String taskId) {
        AgentState.RunConfig config = new AgentState.RunConfig(
                "当前问题", "test-model", "frozen system prompt",
                List.of("document_read"), null, "all", 6);
        return AgentState.create(taskId, "session-1", 1L, config, 0L);
    }
}
