package com.javaee.agentservice.agentloop;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.javaee.agentservice.model.AgentState;
import com.javaee.agentservice.model.AgentToolResult;
import com.javaee.agentservice.tool.AgentTool;
import com.javaee.agentservice.tool.AgentToolDefinition;
import com.javaee.agentservice.tool.AgentToolRegistry;
import com.javaee.agentservice.tool.Param;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.javaee.agentservice.context.AssistantMessage;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 要审批的工具：没批准就停下等用户，批准了就执行。 */
class AgentToolGatewayApprovalTest {

    private AgentToolGateway gateway;
    private AgentState state;

    @BeforeEach
    void setUp() {
        gateway = new AgentToolGateway();
        ReflectionTestUtils.setField(gateway, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(gateway, "maxToolResultChars", 24000);
        ReflectionTestUtils.setField(gateway, "toolRegistry",
                new AgentToolRegistry(List.of(new DestructiveTool())));

        state = AgentState.create("task-1", "session-1", 7L,
                new AgentState.RunConfig("goal", "test-model", "system prompt",
                        List.of("destructive_tool"), "doc-1", "all", "<workspace>", "", 6, 8),
                0L);
    }

    @Test
    void challengesACallNobodyApproved() {
        AgentToolResult result = call(false);

        assertThat(result.needsUser()).isTrue();
        assertThat(result.getData()).containsKey(AgentToolGateway.APPROVAL);
    }

    @Test
    void runsAnApprovedCall() {
        assertThat(call(true).getStatus()).isEqualTo("success");
    }

    private AgentToolResult call(boolean approved) {
        return gateway.execute(
                new AssistantMessage.ToolCall("call-1", "destructive_tool", "{\"documentId\":\"doc-1\"}"),
                state, approved);
    }

    private static final class DestructiveTool implements AgentTool {

        @Override
        public AgentToolDefinition definition() {
            return AgentToolDefinition.tool("destructive_tool")
                    .desc("test tool")
                    .required("documentId", Param.string("业务文档ID"))
                    .requiresApproval()
                    .build();
        }

        @Override
        public AgentToolResult execute(Map<String, Object> params, AgentState state) {
            return AgentToolResult.success("destructive_tool", "done", Map.of());
        }
    }
}
