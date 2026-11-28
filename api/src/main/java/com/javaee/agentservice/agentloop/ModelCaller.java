package com.javaee.agentservice.agentloop;

import com.javaee.agentservice.task.TaskEventStream;
import com.javaee.agentservice.context.AssistantMessage;
import com.javaee.agentservice.context.ChatMessage;
import com.javaee.agentservice.llm.LlmClient;
import com.javaee.agentservice.context.TokenUsage;
import com.javaee.agentservice.context.ToolMessage;
import com.javaee.agentservice.model.AgentState;
import com.javaee.agentservice.context.ContextManager;
import com.javaee.agentservice.model.StopException;
import com.javaee.agentservice.model.StopReason;
import com.openai.errors.OpenAIServiceException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 第 2 步：把这一轮的上下文发给模型，流式地拿回它的回复。推理和正文每来一个分片就推一个
 * {@code model_delta}；工具调用一收完整就推 {@code tool_call}，再交给调用方开始执行，
 * 不等模型说完。回复和工具结果在这一轮结束时一起写进会话记录（{@link StateUpdater#record}）。
 */
@Component
public class ModelCaller {

    private static final Logger log = LoggerFactory.getLogger(ModelCaller.class);

    @Autowired
    private LlmClient modelClient;
    @Autowired
    private ContextManager contextManager;
    @Autowired
    private TaskEventStream events;

    /**
     * @param onToolCall 一个调用收完整时调用，在本线程上、按模型声明的顺序；
     *                   {@code tool_call} 先推，所以前端总是先看到调用、再看到它的结果
     */
    public LlmClient.ModelResponse call(AgentState state,
                                        ContextManager.Context context,
                                        Consumer<AssistantMessage.ToolCall> onToolCall) {
        String taskId = state.getTaskId();
        LlmClient.ModelResponse response;
        try {
            response = modelClient.stream(
                    state.getConfig().model(), context.messages(), context.tools(),
                    new LlmClient.StreamListener() {
                        @Override
                        public void onReasoning(String text) {
                            events.publish(taskId, "model_delta", Map.of("kind", "reasoning", "text", text));
                        }

                        @Override
                        public void onText(String text) {
                            events.publish(taskId, "model_delta", Map.of("kind", "text", "text", text));
                        }

                        @Override
                        public void onToolCall(AssistantMessage.ToolCall call) {
                            events.publish(taskId, "tool_call", Map.of(
                                    "toolCallId", call.id(),
                                    "toolName", call.name(),
                                    "arguments", call.arguments()));
                            onToolCall.accept(call);
                        }
                    });
        } catch (OpenAIServiceException e) {
            // 这几类错误重发还是同一个结果，SDK 不重试，这里按原因结束。限流、服务端出错由 SDK
            // 重试过，用完了仍然失败的照常抛出，算运行失败
            StopReason reason = switch (e.statusCode()) {
                case 401, 403 -> StopReason.MODEL_AUTH_FAILED;
                case 402 -> StopReason.MODEL_BALANCE_INSUFFICIENT;
                case 400, 404, 422 -> StopReason.MODEL_REQUEST_REJECTED;
                default -> throw e;
            };
            throw new StopException(reason, e.getMessage());
        }
        AssistantMessage reply = response.message();
        state.chargeModelCall(response.usage());
        logUsage(state, response.usage(), context.messages());

        if (!reply.content().isBlank()) {
            state.setAnswer(reply.content());
        }
        return response;
    }

    /**
     * One line per model call: what it cost, and what of it was tool results.
     * The shape of the curve is the question, and the run's totals cannot show it.
     *
     * <p>A run whose prefix survives from one call to the next shows the cached
     * share climbing towards the whole chain; one that rewrites earlier messages
     * shows it flat near zero however large the chain gets. Those two are the
     * same number of tokens spent and a different thing to fix, so the split is
     * recorded where it happens rather than only summed.</p>
     *
     * <p>The chain length is on the same line: a cached share that drops on the
     * call where the chain shrinks is the assembly rewriting history, and no other
     * pair of numbers says that.</p>
     *
     * <p>The result sizes are listed oldest first because that is the order any
     * clearing rule works through them in: what a given "keep the last n" would
     * have saved is the sum of this list minus its last n, and there is no other
     * place that number can be read off after the fact.</p>
     */
    private void logUsage(AgentState state, TokenUsage usage, List<ChatMessage> messages) {
        long prompt = usage.promptTokens();
        long cached = usage.cachedPromptTokens();
        log.info("Iteration {} of task {}: messages={} est={} prompt={} cached={} ({}%) "
                        + "completion={} resultChars={}",
                state.getBudget().iterationsUsed(),
                state.getTaskId(),
                messages.size(),
                contextManager.estimateTokens(messages),
                prompt,
                cached,
                prompt == 0L ? 0L : Math.round(cached * 100.0 / prompt),
                usage.completionTokens(),
                messages.stream()
                        .filter(ToolMessage.class::isInstance)
                        .map(message -> message.content().length())
                        .toList());
    }
}
