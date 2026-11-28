package com.javaee.agentservice.agentloop;

import com.javaee.agentservice.model.AgentState;
import com.javaee.agentservice.model.AgentToolResult;
import com.javaee.agentservice.task.TaskEventStream;
import com.javaee.common.security.SecurityContexts;
import com.javaee.agentservice.context.AssistantMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * 第 4 步：执行模型这一轮要的工具调用。单次调用的校验、审批和截断在
 * {@link AgentToolGateway}，这里管的是调用怎么跑。
 *
 * <p>模型流式输出时，调用一收完整就交进来开始跑（{@link #submit}），模型还在继续说；
 * 这一轮说完后按模型声明的顺序收回结果（{@link #await}）。</p>
 *
 * <p>不写会话记录、不写 checkpoint：结果交回去，由下一步按模型声明的顺序记下。
 * 每个调用跑完就推一个 {@code step_tool}，不等同一轮的其他调用。</p>
 *
 * <p>The caller's identity travels with the work. The services underneath still
 * read it off the thread — bucket selection above all — so a worker without it
 * would act as nobody.</p>
 */
@Component
public class ToolExecutor {

    private final ExecutorService pool;

    @Autowired
    private AgentToolGateway toolGateway;
    @Autowired
    private TaskEventStream events;

    public ToolExecutor(@Value("${ai.agent.tool-pool-size:8}") int poolSize) {
        this.pool = Executors.newFixedThreadPool(Math.max(1, poolSize), runnable -> {
            Thread thread = new Thread(runnable, "agent-tool");
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * 交出一个调用，马上返回。同一轮的调用彼此没有先后，交进来就跑。需要用户审批或回答的
     * 调用不执行，作为结果交回，由下一步收集。
     *
     * @param approved 用户批准过这次调用
     */
    public Future<AgentToolResult> submit(AgentState state,
                                          AssistantMessage.ToolCall call,
                                          boolean approved) {
        SecurityContext caller = SecurityContextHolder.getContext();
        return pool.submit(() -> {
            AgentToolResult result = SecurityContexts.callAs(caller,
                    () -> toolGateway.execute(call, state, approved));
            // 需要用户处理的不算跑完，结束事件里会带上它们
            if (!result.needsUser()) {
                publishStep(state, call, result);
            }
            return result;
        });
    }

    /** 反复失败的调用不执行，直接给它一个报错的结果：消息链要求每个调用都有回应。 */
    public Future<AgentToolResult> skip(AgentState state, AssistantMessage.ToolCall call) {
        AgentState.ToolFailure failure = state.failureOf(call);
        AgentToolResult result = AgentToolResult.error(call.name(), "未执行：同样的工具和参数已经连续失败 "
                + failure.failures() + " 次，最近一次的错误：" + failure.error());
        publishStep(state, call, result);
        return CompletableFuture.completedFuture(result);
    }

    /**
     * 按模型声明的顺序收回结果，和谁先跑完无关。
     *
     * @param futures 与 {@code calls} 一一对应，{@link #submit} 交回的
     * @return 与 {@code calls} 一一对应的结果
     */
    public List<AgentToolResult> await(List<AssistantMessage.ToolCall> calls,
                                       List<Future<AgentToolResult>> futures) {
        List<AgentToolResult> results = new ArrayList<>(calls.size());
        for (int i = 0; i < calls.size(); i++) {
            results.add(await(futures.get(i), calls.get(i)));
        }
        return results;
    }

    /**
     * 一批调用一起交出再收回。只有从暂停处续接时用：那时这一批的调用都已经在会话记录里了。
     *
     * @param approved 用户批准过的调用 id
     * @return 与 {@code calls} 一一对应的结果
     */
    public List<AgentToolResult> execute(AgentState state,
                                         List<AssistantMessage.ToolCall> calls,
                                         Set<String> approved) {
        List<Future<AgentToolResult>> futures = new ArrayList<>(calls.size());
        for (AssistantMessage.ToolCall call : calls) {
            futures.add(submit(state, call, approved.contains(call.id())));
        }
        return await(calls, futures);
    }

    /**
     * 调用方说批了哪几次调用，只认运行确实停在那儿等审批的；其余的不算批准，执行时会被重新挑战。
     *
     * <p>要在 {@link AgentState#resume()} 之前读：恢复会清掉状态上记着的待批调用。</p>
     */
    public Set<String> grantedApprovals(AgentState state, List<String> granted) {
        if (granted == null || granted.isEmpty()) {
            return Set.of();
        }
        Set<String> approved = new HashSet<>();
        for (AgentState.Pending pending : state.getPendingInteractions()) {
            if (pending.kind() == AgentState.Pending.Kind.APPROVAL && granted.contains(pending.toolCallId())) {
                approved.add(pending.toolCallId());
            }
        }
        return approved;
    }

    private void publishStep(AgentState state, AssistantMessage.ToolCall call, AgentToolResult result) {
        events.publish(state.getTaskId(), "step_tool", Map.of(
                "toolCallId", call.id(),
                "toolName", call.name(),
                "status", result.getStatus(),
                "message", result.getMessage() == null ? "" : result.getMessage()));
    }

    /**
     * Reads one call's result back. A worker that failed to produce one at all
     * becomes that call's error, so the batch still has a response for it.
     */
    private AgentToolResult await(Future<AgentToolResult> future,
                                  AssistantMessage.ToolCall call) {
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return AgentToolResult.error(call.name(), "Tool execution was interrupted");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            return AgentToolResult.error(call.name(), cause.getMessage());
        }
    }
}
