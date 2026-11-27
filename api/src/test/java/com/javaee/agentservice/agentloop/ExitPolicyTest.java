package com.javaee.agentservice.agentloop;

import com.javaee.agentservice.llm.LlmClient;
import com.javaee.agentservice.context.TokenUsage;
import com.javaee.agentservice.model.StopReason;
import com.javaee.agentservice.context.ContextManager;
import org.junit.jupiter.api.Test;
import com.javaee.agentservice.context.AssistantMessage;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ExitPolicyTest {

    private final ExitPolicy policy = new ExitPolicy();

    @Test
    void keepsGoingWhileTheModelAsksForTools() {
        assertThat(policy.check(context(false), response(searching(), LlmClient.End.COMPLETE))).isEmpty();
    }

    @Test
    void endsAsCompletedWhenTheModelAnswersWithoutTools() {
        assertThat(policy.check(context(false), response(new AssistantMessage("答案"), LlmClient.End.COMPLETE)))
                .contains(StopReason.COMPLETED);
    }

    @Test
    void endsAsBudgetExhaustedWhenTheWrapUpCallAnswers() {
        assertThat(policy.check(context(true),
                response(new AssistantMessage("目前只能说到这里"), LlmClient.End.COMPLETE)))
                .contains(StopReason.BUDGET_EXHAUSTED);
    }

    /** 截断的回答不能当成正常答复交出去。 */
    @Test
    void endsAsTruncatedWhenTheAnswerHitTheOutputLimit() {
        assertThat(policy.check(context(false), response(new AssistantMessage("写到一半"), LlmClient.End.TRUNCATED)))
                .contains(StopReason.OUTPUT_TRUNCATED);
    }

    /** 截断时正在收的调用已经丢掉了，收完整的那些照常执行，接着下一轮。 */
    @Test
    void keepsGoingWhenATruncatedReplyStillHasCompleteCalls() {
        assertThat(policy.check(context(false), response(searching(), LlmClient.End.TRUNCATED))).isEmpty();
    }

    /** 流断开了：收完整的调用照常执行、记下，然后结束，哪怕回复里有调用。 */
    @Test
    void endsAsInterruptedWhenTheStreamBrokeEvenWithCalls() {
        assertThat(policy.check(context(false), response(searching(), LlmClient.End.INTERRUPTED)))
                .contains(StopReason.MODEL_STREAM_INTERRUPTED);
    }

    private AssistantMessage searching() {
        return new AssistantMessage("先查一下", "", List.of(
                new AssistantMessage.ToolCall("call-1", "web_search", "{}")));
    }

    private LlmClient.ModelResponse response(AssistantMessage reply, LlmClient.End end) {
        return new LlmClient.ModelResponse(reply, TokenUsage.zero(), end);
    }

    private ContextManager.Context context(boolean wrapUp) {
        return new ContextManager.Context(List.of(), List.of(), wrapUp);
    }
}
