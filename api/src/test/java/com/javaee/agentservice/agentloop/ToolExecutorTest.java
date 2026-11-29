package com.javaee.agentservice.agentloop;

import com.javaee.agentservice.context.AssistantMessage;
import com.javaee.agentservice.model.AgentState;
import com.javaee.agentservice.model.AgentToolResult;
import com.javaee.agentservice.task.TaskEventStream;
import com.javaee.agentservice.tool.AgentTool;
import com.javaee.agentservice.tool.AgentToolDefinition;
import com.javaee.agentservice.tool.AgentToolRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 一轮里的调用：只读的一起跑，写的按模型给出的顺序一个一个跑。
 *
 * <p>被 {@code held} 的调用开始后停住，直到测试放行；{@code log} 按发生顺序记下每个调用的开始和结束。</p>
 */
class ToolExecutorTest {

    private final List<String> log = Collections.synchronizedList(new ArrayList<>());
    private final CountDownLatch release = new CountDownLatch(1);
    private final CountDownLatch secondStarted = new CountDownLatch(1);
    private String held;
    private ToolExecutor executor;
    private AgentState state;

    @BeforeEach
    void setUp() {
        AgentToolGateway gateway = mock(AgentToolGateway.class);
        when(gateway.execute(any(), any(), anyBoolean())).thenAnswer(invocation -> {
            AssistantMessage.ToolCall call = invocation.getArgument(0);
            log.add("start " + call.id());
            if (call.id().equals(held)) {
                release.await(5, TimeUnit.SECONDS);
            } else {
                secondStarted.countDown();
            }
            log.add("end " + call.id());
            return AgentToolResult.success(call.name(), "done", Map.of());
        });

        executor = new ToolExecutor(4);
        ReflectionTestUtils.setField(executor, "toolGateway", gateway);
        ReflectionTestUtils.setField(executor, "events", mock(TaskEventStream.class));
        ReflectionTestUtils.setField(executor, "toolRegistry",
                new AgentToolRegistry(List.of(tool("read_tool", true), tool("write_tool", false))));

        state = AgentState.create("task-1", "session-1", 7L,
                new AgentState.RunConfig("goal", "test-model", "system prompt",
                        List.of("read_tool", "write_tool"), null, "all", 6),
                0L);
    }

    @Test
    void readsRunAlongsideEachOther() throws Exception {
        held = "r1";
        ToolExecutor.Batch batch = executor.batch(state);
        Future<AgentToolResult> first = batch.submit(call("r1", "read_tool"), false);
        Future<AgentToolResult> second = batch.submit(call("r2", "read_tool"), false);

        // r1 还停着，r2 已经开始
        assertThat(secondStarted.await(5, TimeUnit.SECONDS)).isTrue();
        release.countDown();
        first.get();
        second.get();
    }

    @Test
    void aWriteWaitsForTheCallsBeforeIt() throws Exception {
        held = "r1";
        ToolExecutor.Batch batch = executor.batch(state);
        Future<AgentToolResult> read = batch.submit(call("r1", "read_tool"), false);
        Future<AgentToolResult> write = batch.submit(call("w1", "write_tool"), false);

        assertThat(secondStarted.await(300, TimeUnit.MILLISECONDS)).isFalse();
        release.countDown();
        read.get();
        write.get();
        assertThat(log).containsExactly("start r1", "end r1", "start w1", "end w1");
    }

    @Test
    void aReadAfterAWriteWaitsForIt() throws Exception {
        held = "w1";
        ToolExecutor.Batch batch = executor.batch(state);
        Future<AgentToolResult> write = batch.submit(call("w1", "write_tool"), false);
        Future<AgentToolResult> read = batch.submit(call("r2", "read_tool"), false);

        assertThat(secondStarted.await(300, TimeUnit.MILLISECONDS)).isFalse();
        release.countDown();
        write.get();
        read.get();
        assertThat(log).containsExactly("start w1", "end w1", "start r2", "end r2");
    }

    private AssistantMessage.ToolCall call(String id, String name) {
        return new AssistantMessage.ToolCall(id, name, "{}");
    }

    record NoArgs() {
    }

    private static AgentTool<NoArgs> tool(String name, boolean readOnly) {
        return new AgentTool<>() {
            @Override
            public AgentToolDefinition definition() {
                AgentToolDefinition.Builder builder =
                        AgentToolDefinition.tool(name).desc("test tool").args(NoArgs.class);
                return (readOnly ? builder.readOnly() : builder).build();
            }

            @Override
            public AgentToolResult execute(NoArgs args, AgentState state) {
                throw new UnsupportedOperationException("the gateway is stubbed");
            }
        };
    }
}
