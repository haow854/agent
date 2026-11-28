package com.javaee.agentservice.model;

import com.javaee.agentservice.context.AssistantMessage;
import com.javaee.agentservice.context.TokenUsage;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentStateTest {

    @Test
    void pausingAndResumingMovesThePendingCallsInAndOut() {
        AgentState state = running();

        state.pause(List.of(AgentState.Pending.askUser("call-1", "ask_user")));
        assertThat(state.getStatus()).isEqualTo(AgentState.TaskStatus.WAITING_USER);
        state.validate();

        state.resume();
        assertThat(state.getStatus()).isEqualTo(AgentState.TaskStatus.RUNNING);
        assertThat(state.getPendingInteractions()).isEmpty();
        state.validate();
    }

    @Test
    void pausingWithoutAReasonIsRejected() {
        assertThatThrownBy(() -> running().pause(null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> running().pause(List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** One batch costs one interruption, however many calls needed a user. */
    @Test
    void aPauseCarriesEveryCallOfTheBatchThatNeededTheUser() {
        AgentState state = running();
        state.pause(List.of(
                AgentState.Pending.approval("call-1", "delete_text"),
                AgentState.Pending.approval("call-2", "delete_text")));

        assertThat(state.getPendingInteractions())
                .extracting(AgentState.Pending::toolCallId)
                .containsExactly("call-1", "call-2");
        state.validate();
    }

    @Test
    void onlyAPausedRunCanBeResumed() {
        assertThatThrownBy(() -> running().resume())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("RUNNING");
    }

    @Test
    void aFinishedRunCannotBeAdvancedAgain() {
        AgentState state = running();
        state.finish(AgentState.TaskStatus.SUCCEEDED, "completed", "done");

        assertThatThrownBy(() -> state.pause(List.of(AgentState.Pending.askUser("call-1", "ask_user"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SUCCEEDED");
        assertThatThrownBy(() -> state.finish(AgentState.TaskStatus.FAILED, "run_failed", null))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void terminalStatusMustBeTerminal() {
        assertThatThrownBy(() ->
                running().finish(AgentState.TaskStatus.RUNNING, "nope", null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void exhaustsTheBudgetOnRoundsOnly() {
        AgentState state = running(config(2));
        state.chargeToolCall();
        state.chargeToolCall();
        state.chargeToolCall();
        state.chargeModelCall(TokenUsage.zero());
        assertThat(state.budgetExhausted()).isFalse();

        state.chargeModelCall(TokenUsage.zero());
        assertThat(state.budgetExhausted()).isTrue();
    }

    /**
     * Tokens are counted and reported, not spent against a ceiling. A cumulative
     * total says nothing about whether the next request fits — ten turns of a
     * chain the model reads happily add up to more than one it would refuse —
     * so the limit that mattered was never the one this measured.
     */
    @Test
    void countsTokensWithoutStoppingTheRunOverThem() {
        AgentState state = running(config(99));
        state.chargeModelCall(new TokenUsage(1_000_000L, 0L, 1_000_000L));

        assertThat(state.budgetExhausted()).isFalse();
        assertThat(state.getBudget().usage().promptTokens()).isEqualTo(1_000_000L);
    }

    /** 同一个工具、同样的参数算同一个调用，不看调用 id；成功一次就删掉它的记录。 */
    @Test
    void tracksFailuresPerCallAndForgetsACallOnceItSucceeds() {
        AgentState state = running();
        AssistantMessage.ToolCall first = read("call-1", "a");
        AssistantMessage.ToolCall again = read("call-2", "a");
        AssistantMessage.ToolCall other = read("call-3", "b");

        state.recordToolResult(first, AgentToolResult.error("document_read", "文档不存在"));
        state.recordToolResult(again, AgentToolResult.error("document_read", "文档不存在"));
        state.recordToolResult(other, AgentToolResult.success("document_read", "ok", Map.of()));

        assertThat(state.failureOf(first).failures()).isEqualTo(2);
        assertThat(state.failureOf(first).error()).isEqualTo("文档不存在");
        assertThat(state.failureOf(other)).isNull();

        state.recordToolResult(again, AgentToolResult.success("document_read", "ok", Map.of()));
        assertThat(state.failureOf(first)).isNull();
    }

    @Test
    void aCopyDoesNotShareMutableState() {
        AgentState state = running();
        AgentState copy = state.copy();
        copy.recordArtifact(new AgentState.Artifact("documentId", "doc-1", "A"));
        copy.chargeToolCall();

        assertThat(state.getArtifacts()).isEmpty();
        assertThat(state.getBudget().toolCallsUsed()).isZero();
    }

    private AgentState running() {
        return running(config(6));
    }

    private AssistantMessage.ToolCall read(String id, String documentId) {
        return new AssistantMessage.ToolCall(id, "document_read", "{\"documentId\":\"" + documentId + "\"}");
    }

    private AgentState running(AgentState.RunConfig config) {
        return AgentState.create("task-1", "session-1", 1L, config, 0L);
    }

    private AgentState.RunConfig config(int maxIterations) {
        return new AgentState.RunConfig(
                "summarize", "test-model", "system prompt",
                List.of("text_analyze"), null, "all", maxIterations);
    }
}
