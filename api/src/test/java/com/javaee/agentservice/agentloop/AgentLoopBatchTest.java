package com.javaee.agentservice.agentloop;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.javaee.agentservice.task.TaskEventStream;
import com.javaee.agentservice.model.AgentState;
import com.javaee.agentservice.model.AgentToolResult;
import com.javaee.agentservice.model.Checkpoint;
import com.javaee.agentservice.prompt.PromptEngineeringService;
import com.javaee.agentservice.context.AutoCompactor;
import com.javaee.agentservice.context.ContextManager;
import com.javaee.agentservice.context.MicroCompactor;
import com.javaee.agentservice.session.SessionManager;
import com.javaee.agentservice.task.CheckpointStore;
import com.javaee.agentservice.tool.AgentToolDefinition;
import com.javaee.agentservice.tool.AgentToolRegistry;
import com.javaee.agentservice.llm.LlmClient;
import com.javaee.agentservice.context.ModelToolDefinition;
import com.javaee.agentservice.context.TokenUsage;
import com.openai.core.http.Headers;
import com.openai.errors.UnexpectedStatusCodeException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import com.javaee.agentservice.context.AssistantMessage;
import com.javaee.agentservice.context.ChatMessage;
import com.javaee.agentservice.context.UserMessage;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * One round: the model streams its reply, each call starts as soon as it is
 * complete, and the reply and the results are recorded together at the end. A
 * call needing the user is collected rather than ending the round, so one round
 * costs one interruption.
 *
 * <p>The loop runs with its five real steps; only what they reach outside the
 * process — the model, the stores, the tools — is stubbed.</p>
 */
class AgentLoopBatchTest {

    private AgentLoop runner;
    private AgentToolGateway toolGateway;
    private ContextManager contextManager;
    private SessionManager sessionManager;
    private CheckpointStore checkpointStore;
    private LlmClient modelClient;
    private AgentToolRegistry toolRegistry;
    private TaskEventStream events;

    @BeforeEach
    void setUp() {
        toolGateway = mock(AgentToolGateway.class);
        sessionManager = mock(SessionManager.class);
        checkpointStore = mock(CheckpointStore.class);
        modelClient = mock(LlmClient.class);
        toolRegistry = mock(AgentToolRegistry.class);
        events = mock(TaskEventStream.class);

        when(checkpointStore.save(any())).thenReturn(true);
        when(checkpointStore.commit(any(), any())).thenCallRealMethod();
        when(toolRegistry.modelTools(any())).thenReturn(List.of(
                new ModelToolDefinition("web_search", "search", Map.of())));
        // web_search、text_analyze 和真实的一样是只读的，同一轮里一起跑；其余的按写排队
        when(toolRegistry.get(anyString())).thenAnswer(invocation -> {
            String name = invocation.getArgument(0);
            AgentToolDefinition.Builder tool = AgentToolDefinition.tool(name);
            return List.of("web_search", "text_analyze").contains(name) ? tool.readOnly().build() : tool.build();
        });

        // The chain itself comes from the session history, which is stubbed
        // out; what prepare() does with it is the real thing.
        contextManager = spy(new ContextManager());
        doAnswer(invocation -> new ArrayList<>()).when(contextManager).buildMessages(any());
        ReflectionTestUtils.setField(contextManager, "autoCompactor", mock(AutoCompactor.class));
        ReflectionTestUtils.setField(contextManager, "microCompactor", mock(MicroCompactor.class));
        ReflectionTestUtils.setField(contextManager, "sessionManager", sessionManager);
        ReflectionTestUtils.setField(contextManager, "compactAtRatio", 0.9);
        ReflectionTestUtils.setField(contextManager, "compactTargetRatio", 0.8);
        ReflectionTestUtils.setField(contextManager, "toolRegistry", toolRegistry);
        ReflectionTestUtils.setField(
                contextManager, "promptEngineeringService", new PromptEngineeringService());

        ModelCaller modelCaller = new ModelCaller();
        ReflectionTestUtils.setField(modelCaller, "modelClient", modelClient);
        ReflectionTestUtils.setField(modelCaller, "contextManager", contextManager);
        ReflectionTestUtils.setField(modelCaller, "events", events);

        ToolExecutor toolExecutor = new ToolExecutor(4);
        ReflectionTestUtils.setField(toolExecutor, "toolGateway", toolGateway);
        ReflectionTestUtils.setField(toolExecutor, "toolRegistry", toolRegistry);
        ReflectionTestUtils.setField(toolExecutor, "events", events);

        StateUpdater stateUpdater = new StateUpdater();
        ReflectionTestUtils.setField(stateUpdater, "sessionManager", sessionManager);
        ReflectionTestUtils.setField(stateUpdater, "objectMapper", new ObjectMapper());

        ExitPolicy exitPolicy = new ExitPolicy();
        ReflectionTestUtils.setField(exitPolicy, "maxSameCallFailures", 2);

        runner = new AgentLoop();
        ReflectionTestUtils.setField(runner, "contextManager", contextManager);
        ReflectionTestUtils.setField(runner, "modelCaller", modelCaller);
        ReflectionTestUtils.setField(runner, "exitPolicy", exitPolicy);
        ReflectionTestUtils.setField(runner, "toolExecutor", toolExecutor);
        ReflectionTestUtils.setField(runner, "stateUpdater", stateUpdater);
        ReflectionTestUtils.setField(runner, "checkpointStore", checkpointStore);
    }

    /**
     * A call needing the user is collected rather than ending the batch, so the
     * rest is still recorded and the user is asked once. Nothing is written for
     * the collected call, which is what leaves it outstanding for the resume.
     */
    @Test
    void recordsTheRestOfTheBatchWhenOneCallNeedsTheUser() {
        model(reply(call("call-ask", "ask_user"), call("call-search", "web_search")));
        when(toolGateway.execute(any(), any(), anyBoolean()))
                .thenAnswer(invocation -> {
                    AssistantMessage.ToolCall call = invocation.getArgument(0);
                    return "call-ask".equals(call.id())
                            ? AgentToolResult.needsAnswer("ask_user")
                            : AgentToolResult.success("web_search", "ok", Map.of());
                });

        Checkpoint result = runner.run(checkpoint(running()), Map.of(), List.of());

        ArgumentCaptor<String> appended = ArgumentCaptor.forClass(String.class);
        verify(sessionManager).appendTool(any(), any(), appended.capture(), any(), any());
        assertThat(appended.getValue()).isEqualTo("call-search");
        assertThat(result.state().getStatus()).isEqualTo(AgentState.TaskStatus.WAITING_USER);
        assertThat(result.state().getPendingInteractions())
                .extracting(AgentState.Pending::toolCallId)
                .containsExactly("call-ask");
    }

    /**
     * The round is recorded once its calls have run: the reply first, then the
     * results. Nothing of it is on the record while the tools are still going.
     */
    @Test
    void recordsTheReplyAndItsResultsTogetherAtTheEndOfTheRound() {
        model(reply(call("call-1", "web_search")), new AssistantMessage("done"));
        when(toolGateway.execute(any(), any(), anyBoolean()))
                .thenReturn(AgentToolResult.success("web_search", "ok", Map.of()));

        runner.run(checkpoint(running()), Map.of(), List.of());

        InOrder order = inOrder(toolGateway, sessionManager);
        order.verify(toolGateway).execute(any(), any(), anyBoolean());
        order.verify(sessionManager).appendAssistant(any(), any(), any(), any(), any());
        order.verify(sessionManager).appendTool(any(), any(), eq("call-1"), any(), any());
        // The final answer is recorded too, as a round of its own.
        verify(sessionManager, times(2)).appendAssistant(any(), any(), any(), any(), any());
    }

    /**
     * Execution is concurrent, recording is not. The latch only clears because
     * the second call is already running while the first waits on it — serial
     * execution would never reach it — and the entries still land in the order
     * the model declared them.
     */
    @Test
    void recordsInTheOrderTheModelDeclaredHoweverTheCallsInterleave() {
        model(reply(call("call-slow", "web_search"), call("call-fast", "text_analyze")),
                new AssistantMessage("done"));
        CountDownLatch fastStarted = new CountDownLatch(1);
        AtomicBoolean ranTogether = new AtomicBoolean();
        when(toolGateway.execute(any(), any(), anyBoolean())).thenAnswer(invocation -> {
            AssistantMessage.ToolCall call = invocation.getArgument(0);
            if ("call-slow".equals(call.id())) {
                ranTogether.set(fastStarted.await(5, TimeUnit.SECONDS));
            } else {
                fastStarted.countDown();
            }
            return AgentToolResult.success(call.name(), "ok", Map.of());
        });

        runner.run(checkpoint(running()), Map.of(), List.of());

        assertThat(ranTogether).isTrue();
        ArgumentCaptor<String> appended = ArgumentCaptor.forClass(String.class);
        verify(sessionManager, times(2))
                .appendTool(any(), any(), appended.capture(), any(), any());
        assertThat(appended.getAllValues()).containsExactly("call-slow", "call-fast");
    }

    /**
     * A finished call is shown right away, not once its batch is done. The slow
     * call only returns after the fast one's result has gone out.
     */
    @Test
    void publishesEachResultAsSoonAsItsCallFinishes() {
        model(reply(call("call-slow", "web_search"), call("call-fast", "text_analyze")),
                new AssistantMessage("done"));
        CountDownLatch fastPublished = new CountDownLatch(1);
        doAnswer(invocation -> {
            Map<String, Object> data = invocation.getArgument(2);
            if ("call-fast".equals(data.get("toolCallId"))) {
                fastPublished.countDown();
            }
            return null;
        }).when(events).publish(anyString(), eq("step_tool"), anyMap());
        AtomicBoolean sawItFirst = new AtomicBoolean();
        when(toolGateway.execute(any(), any(), anyBoolean())).thenAnswer(invocation -> {
            AssistantMessage.ToolCall call = invocation.getArgument(0);
            if ("call-slow".equals(call.id())) {
                sawItFirst.set(fastPublished.await(5, TimeUnit.SECONDS));
            }
            return AgentToolResult.success(call.name(), "ok", Map.of());
        });

        runner.run(checkpoint(running()), Map.of(), List.of());

        assertThat(sawItFirst).isTrue();
    }

    /**
     * A call starts the moment it is complete, while the model is still talking.
     * The second call is only handed out once the first is already running —
     * a loop that waited for the whole reply would never let the latch clear.
     */
    @Test
    void startsEachCallBeforeTheModelHasFinished() {
        AssistantMessage.ToolCall first = call("call-1", "web_search");
        AssistantMessage.ToolCall second = call("call-2", "web_search");
        CountDownLatch firstRunning = new CountDownLatch(1);
        AtomicBoolean startedEarly = new AtomicBoolean();
        when(modelClient.stream(any(), any(), any(), any()))
                .thenAnswer(invocation -> {
                    LlmClient.StreamListener listener = invocation.getArgument(3);
                    listener.onToolCall(first);
                    startedEarly.set(firstRunning.await(5, TimeUnit.SECONDS));
                    listener.onToolCall(second);
                    return new LlmClient.ModelResponse(
                            reply(first, second), TokenUsage.zero(), LlmClient.End.COMPLETE);
                })
                .thenReturn(new LlmClient.ModelResponse(
                        new AssistantMessage("done"), TokenUsage.zero(), LlmClient.End.COMPLETE));
        when(toolGateway.execute(any(), any(), anyBoolean())).thenAnswer(invocation -> {
            AssistantMessage.ToolCall call = invocation.getArgument(0);
            if ("call-1".equals(call.id())) {
                firstRunning.countDown();
            }
            return AgentToolResult.success(call.name(), "ok", Map.of());
        });

        Checkpoint result = runner.run(checkpoint(running()), Map.of(), List.of());

        assertThat(startedEarly).isTrue();
        ArgumentCaptor<String> appended = ArgumentCaptor.forClass(String.class);
        verify(sessionManager, times(2)).appendTool(any(), any(), appended.capture(), any(), any());
        assertThat(appended.getAllValues()).containsExactly("call-1", "call-2");
        assertThat(result.state().getStoppedReason()).isEqualTo("completed");
    }

    /**
     * What the model says goes out piece by piece, and a call is announced
     * before anything is heard of its result.
     */
    @Test
    void streamsTheOutputAndAnnouncesEachCallBeforeItsResult() {
        AssistantMessage.ToolCall search = call("call-1", "web_search");
        when(modelClient.stream(any(), any(), any(), any()))
                .thenAnswer(invocation -> {
                    LlmClient.StreamListener listener = invocation.getArgument(3);
                    listener.onReasoning("先查");
                    listener.onText("我查一下");
                    listener.onToolCall(search);
                    return new LlmClient.ModelResponse(
                            new AssistantMessage("我查一下", "先查", List.of(search)),
                            TokenUsage.zero(), LlmClient.End.COMPLETE);
                })
                .thenReturn(new LlmClient.ModelResponse(
                        new AssistantMessage("done"), TokenUsage.zero(), LlmClient.End.COMPLETE));
        when(toolGateway.execute(any(), any(), anyBoolean()))
                .thenReturn(AgentToolResult.success("web_search", "ok", Map.of()));

        runner.run(checkpoint(running()), Map.of(), List.of());

        InOrder order = inOrder(events);
        order.verify(events).publish("task-1", "model_delta", Map.of("kind", "reasoning", "text", "先查"));
        order.verify(events).publish("task-1", "model_delta", Map.of("kind", "text", "text", "我查一下"));
        order.verify(events).publish("task-1", "tool_call", Map.of(
                "toolCallId", "call-1", "toolName", "web_search", "arguments", "{}"));
        order.verify(events).publish(eq("task-1"), eq("step_tool"), anyMap());
    }

    /**
     * The stream broke after a call was handed out. That call has already run,
     * so it goes on the record with its result before the run ends — the chain
     * is whole and the next message can carry on from it.
     */
    @Test
    void recordsTheCallsHandedOutBeforeTheStreamBroke() {
        model(new LlmClient.ModelResponse(
                reply(call("call-1", "web_search")), TokenUsage.zero(), LlmClient.End.INTERRUPTED));
        when(toolGateway.execute(any(), any(), anyBoolean()))
                .thenReturn(AgentToolResult.success("web_search", "ok", Map.of()));

        Checkpoint result = runner.run(checkpoint(running()), Map.of(), List.of());

        verify(sessionManager).appendAssistant(any(), any(), any(), any(), any());
        verify(sessionManager).appendTool(any(), any(), eq("call-1"), any(), any());
        verify(modelClient, times(1)).stream(any(), any(), any(), any());
        assertThat(result.state().getStatus()).isEqualTo(AgentState.TaskStatus.FAILED);
        assertThat(result.state().getStoppedReason()).isEqualTo("model_stream_interrupted");
    }

    @Test
    void collectsEveryApprovalOfTheBatchIntoASinglePause() {
        model(reply(call("call-1", "document_delete"), call("call-2", "document_delete")));
        when(toolGateway.execute(any(), any(), anyBoolean())).thenReturn(AgentToolResult.needsApproval("document_delete"));

        Checkpoint result = runner.run(checkpoint(running()), Map.of(), List.of());

        assertThat(result.state().getStatus()).isEqualTo(AgentState.TaskStatus.WAITING_USER);
        assertThat(result.state().getPendingInteractions())
                .extracting(AgentState.Pending::toolCallId)
                .containsExactly("call-1", "call-2");
        assertThat(result.state().getPendingInteractions())
                .extracting(AgentState.Pending::kind)
                .containsOnly(AgentState.Pending.Kind.APPROVAL);
        // Neither call was answered, so both stay outstanding on the chain —
        // and neither is charged, because the resume that runs them will be.
        verify(sessionManager).appendAssistant(any(), any(), any(), any(), any());
        verify(sessionManager, never()).appendTool(any(), any(), any(), any(), any());
        assertThat(result.state().getBudget().toolCallsUsed()).isZero();
    }

    /** A grant authorises the one call it names. */
    @Test
    void matchesGrantsBackToTheCallsTheyWereGivenFor() {
        pending(call("call-1", "document_delete"), call("call-2", "document_delete"));
        model(new AssistantMessage("done"));
        when(toolGateway.execute(any(), any(), anyBoolean()))
                .thenReturn(AgentToolResult.success("document_delete", "deleted", Map.of()));

        AgentState paused = running();
        paused.pause(List.of(
                AgentState.Pending.approval("call-1", "document_delete"),
                AgentState.Pending.approval("call-2", "document_delete")));

        runner.run(checkpoint(paused), Map.of(), List.of("call-2"));

        ArgumentCaptor<AssistantMessage.ToolCall> calls = ArgumentCaptor.forClass(AssistantMessage.ToolCall.class);
        ArgumentCaptor<Boolean> granted = ArgumentCaptor.forClass(Boolean.class);
        verify(toolGateway, times(2)).execute(calls.capture(), any(), granted.capture());
        // call-1 was not granted, so it goes in unauthorised and is challenged
        // again. The batch runs at once, so which one ran first says nothing.
        Map<String, Boolean> byCall = new LinkedHashMap<>();
        for (int i = 0; i < 2; i++) {
            byCall.put(calls.getAllValues().get(i).id(), granted.getAllValues().get(i));
        }
        assertThat(byCall).containsEntry("call-1", false).containsEntry("call-2", true);
        // The paused reply is already on the record; the resume adds results only.
        verify(sessionManager, times(1)).appendAssistant(any(), any(), any(), any(), any());
    }

    @Test
    void answersEveryQuestionOfAPausedBatchBeforeRebuildingTheChain() {
        pending();
        model(new AssistantMessage("done"));

        AgentState paused = running();
        paused.pause(List.of(
                AgentState.Pending.askUser("call-1", "ask_user"),
                AgentState.Pending.askUser("call-2", "ask_user")));

        Checkpoint result = runner.run(checkpoint(paused),
                Map.of("call-1", "第一个答案", "call-2", "第二个答案"), List.of());

        ArgumentCaptor<String> appended = ArgumentCaptor.forClass(String.class);
        verify(sessionManager, times(2))
                .appendTool(any(), any(), appended.capture(), any(), any());
        assertThat(appended.getAllValues()).containsExactly("call-1", "call-2");
        assertThat(result.state().getStatus()).isEqualTo(AgentState.TaskStatus.SUCCEEDED);
    }

    /**
     * The round that uses up the last iteration still runs its whole batch —
     * half a batch would leave calls on the chain with no response. The next
     * turn goes out with no tools, and says so, so the run ends with the answer
     * it can already give rather than with an error.
     */
    @Test
    void overrunsBudgetThenAnswersWithoutTools() {
        model(reply(call("call-1", "web_search"), call("call-2", "web_search")),
                new AssistantMessage("目前只能说到这里"));
        when(toolGateway.execute(any(), any(), anyBoolean()))
                .thenReturn(AgentToolResult.success("web_search", "ok", Map.of()));

        Checkpoint result = runner.run(checkpoint(running(1)), Map.of(), List.of());

        verify(toolGateway, times(2)).execute(any(), any(), anyBoolean());
        assertThat(result.state().getBudget().toolCallsUsed()).isEqualTo(2);

        ArgumentCaptor<List<ModelToolDefinition>> tools =
                ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<List<ChatMessage>> sent = ArgumentCaptor.forClass(List.class);
        verify(modelClient, times(2)).stream(any(), sent.capture(), tools.capture(), any());
        assertThat(tools.getValue()).isEmpty();
        // Silently withdrawing the tools the system prompt promised reads as a
        // malfunction, so the turn that loses them says why.
        assertThat(sent.getValue()).extracting(ChatMessage::content)
                .anyMatch(text -> text != null && text.contains("轮数已用完"));

        assertThat(result.state().getStatus())
                .isEqualTo(AgentState.TaskStatus.SUCCEEDED);
        assertThat(result.state().getStoppedReason()).isEqualTo("budget_exhausted");
        assertThat(result.state().getAnswer()).isEqualTo("目前只能说到这里");
    }

    /** With budget to spare the next turn still gets tools, so nothing is cut short. */
    @Test
    void keepsToolsWhileBudgetRemains() {
        model(reply(call("call-1", "web_search"), call("call-2", "web_search")),
                new AssistantMessage("done"));
        when(toolGateway.execute(any(), any(), anyBoolean()))
                .thenReturn(AgentToolResult.success("web_search", "ok", Map.of()));

        Checkpoint result = runner.run(checkpoint(running(6)), Map.of(), List.of());

        ArgumentCaptor<List<ModelToolDefinition>> tools =
                ArgumentCaptor.forClass(List.class);
        verify(modelClient, times(2)).stream(any(), any(), tools.capture(), any());
        assertThat(tools.getValue()).isNotEmpty();
        assertThat(result.state().getBudget().toolCallsUsed()).isEqualTo(2);
        assertThat(result.state().getStoppedReason()).isEqualTo("completed");
    }

    /** 回答写到一半被截断：记下来，但不当成正常答复。 */
    @Test
    void endsAsTruncatedWhenTheAnswerHitTheOutputLimit() {
        model(new LlmClient.ModelResponse(
                new AssistantMessage("写到一半"), TokenUsage.zero(), LlmClient.End.TRUNCATED));

        Checkpoint result = runner.run(checkpoint(running()), Map.of(), List.of());

        assertThat(result.state().getStatus()).isEqualTo(AgentState.TaskStatus.FAILED);
        assertThat(result.state().getStoppedReason()).isEqualTo("output_truncated");
        verify(sessionManager).appendAssistant(any(), any(), eq("写到一半"), any(), any());
    }

    /**
     * A step that cannot go on ends the run with its own reason. Here the chain
     * outgrows the window and there is nothing earlier to fold, so the model is
     * never called.
     */
    @Test
    void endsWithTheReasonAStepStoppedOn() {
        doAnswer(invocation -> new ArrayList<>(List.of(new UserMessage("很长的文档".repeat(20)))))
                .when(contextManager).buildMessages(any());
        ReflectionTestUtils.setField(contextManager, "contextWindowTokens", 10L);

        Checkpoint result = runner.run(checkpoint(running()), Map.of(), List.of());

        verify(modelClient, never()).stream(any(), any(), any(), any());
        assertThat(result.state().getStatus()).isEqualTo(AgentState.TaskStatus.FAILED);
        assertThat(result.state().getStoppedReason()).isEqualTo("context_exhausted");
    }

    /**
     * 模型一直原样发同一个失败的调用：前 2 次执行；第 3 次不执行，结果里提示换方法，运行继续；
     * 第 4 次还是原样发，不执行，这一轮跑完就停。
     */
    @Test
    void refusesACallThatKeptFailingThenStopsWhenItComesBackAgain() {
        model(reply(call("call-1", "web_search")));
        when(toolGateway.execute(any(), any(), anyBoolean()))
                .thenReturn(AgentToolResult.error("web_search", "搜索服务不可用"));

        Checkpoint result = runner.run(checkpoint(running()), Map.of(), List.of());

        verify(toolGateway, times(2)).execute(any(), any(), anyBoolean());
        verify(modelClient, times(4)).stream(any(), any(), any(), any());
        verify(sessionManager).appendTool(any(), any(), eq("call-1"), eq("web_search"),
                contains("未执行：同样的工具和参数已经连续失败 2 次，再发结果也一样。不要原样重发，换参数或换工具。"));
        verify(sessionManager).appendTool(any(), any(), eq("call-1"), eq("web_search"),
                contains("已经连续失败 3 次"));
        assertThat(result.state().getStoppedReason()).isEqualTo("repeated_tool_failure");
    }

    /**
     * 重发还是同一个结果的错误按原因结束；限流和服务端出错是 SDK 重试用完之后才到这里的，
     * 仍算运行失败。
     */
    @ParameterizedTest
    @CsvSource({
            "401, model_auth_failed",
            "403, model_auth_failed",
            "402, model_balance_insufficient",
            "400, model_request_rejected",
            "404, model_request_rejected",
            "422, model_request_rejected",
            "429, run_failed",
            "503, run_failed"
    })
    void endsWithTheReasonTheModelServiceGave(int status, String reason) {
        when(modelClient.stream(any(), any(), any(), any())).thenThrow(
                UnexpectedStatusCodeException.builder()
                        .statusCode(status)
                        .headers(Headers.builder().build())
                        .build());

        Checkpoint result = runner.run(checkpoint(running()), Map.of(), List.of());

        assertThat(result.state().getStatus()).isEqualTo(AgentState.TaskStatus.FAILED);
        assertThat(result.state().getStoppedReason()).isEqualTo(reason);
    }

    /** The model's replies, one per round, in order; each one said in full. */
    private void model(AssistantMessage first, AssistantMessage... rest) {
        LlmClient.ModelResponse[] responses = new LlmClient.ModelResponse[rest.length + 1];
        responses[0] = new LlmClient.ModelResponse(first, TokenUsage.zero(), LlmClient.End.COMPLETE);
        for (int i = 0; i < rest.length; i++) {
            responses[i + 1] = new LlmClient.ModelResponse(rest[i], TokenUsage.zero(), LlmClient.End.COMPLETE);
        }
        model(responses);
    }

    /**
     * The model's responses, one per round, the last repeating. Each is streamed
     * the way the client does it: the text, then every call it hands out, in order.
     */
    private void model(LlmClient.ModelResponse... responses) {
        Deque<LlmClient.ModelResponse> queue = new ArrayDeque<>(List.of(responses));
        when(modelClient.stream(any(), any(), any(), any())).thenAnswer(invocation -> {
            LlmClient.StreamListener listener = invocation.getArgument(3);
            LlmClient.ModelResponse response = queue.size() > 1 ? queue.poll() : queue.peek();
            if (!response.message().content().isEmpty()) {
                listener.onText(response.message().content());
            }
            response.message().toolCalls().forEach(listener::onToolCall);
            return response;
        });
    }

    /** What a paused run left without a response on the chain. */
    private void pending(AssistantMessage.ToolCall... calls) {
        doReturn(List.of(calls)).when(contextManager).pendingToolCalls(any(List.class));
    }

    private AssistantMessage reply(AssistantMessage.ToolCall... calls) {
        return new AssistantMessage("", "", List.of(calls));
    }

    private AssistantMessage.ToolCall call(String id, String name) {
        return new AssistantMessage.ToolCall(id, name, "{}");
    }

    private Checkpoint checkpoint(AgentState state) {
        return Checkpoint.initial(state, 1_000L);
    }

    private AgentState running() {
        return running(6);
    }

    private AgentState running(int maxIterations) {
        AgentState.RunConfig config = new AgentState.RunConfig(
                "delete them", "test-model", "system prompt",
                List.of("web_search", "ask_user", "document_delete"),
                null, "all", maxIterations);
        return AgentState.create(
                "task-1", "session-1", 1L, config, 0L);
    }
}
