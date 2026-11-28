package com.javaee.agentservice.agentloop;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.javaee.agentservice.model.AgentState;
import com.javaee.agentservice.model.AgentToolResult;
import com.javaee.agentservice.session.SessionManager;
import com.javaee.agentservice.session.ToolCall;
import com.javaee.agentservice.context.AssistantMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 第 5 步：把这一轮记进会话记录和运行状态，交给下一轮。
 *
 * <p>只更新状态和会话记录，不写 checkpoint：那是主循环的事。</p>
 */
@Component
public class StateUpdater {

    @Autowired
    private SessionManager sessionManager;
    @Autowired
    private ObjectMapper objectMapper;

    /**
     * 一轮结束时一起写：先写模型的回复，再按它声明的顺序写工具结果。放在一个事务里，
     * 一轮要么整轮在记录里，要么都不在，不会留下有调用没结果的半截。
     *
     * @param results 与回复里的调用一一对应
     * @return 需要用户处理的调用；空表示可以进入下一轮
     */
    @Transactional
    public List<AgentState.Pending> record(AgentState state,
                                           AssistantMessage reply,
                                           List<AgentToolResult> results) {
        sessionManager.appendAssistant(state.getSessionId(), state.getTaskId(),
                reply.content(), reply.reasoning(),
                reply.toolCalls().stream()
                        .map(call -> new ToolCall(call.id(), "function", call.name(), call.arguments()))
                        .toList());
        return recordResults(state, reply.toolCalls(), results);
    }

    /**
     * 按模型声明的顺序，逐个把结果写进会话记录、计费、更新调用的错误记录、记下产物。
     *
     * <p>需要用户审批或回答的调用不写任何记录：链上留着它没有回应，续接时才执行。
     * 它们被收集起来一起交回，一批只打断用户一次。</p>
     *
     * @param results 与 {@code calls} 一一对应
     * @return 需要用户处理的调用；空表示可以进入下一轮
     */
    @Transactional
    public List<AgentState.Pending> recordResults(AgentState state,
                                                  List<AssistantMessage.ToolCall> calls,
                                                  List<AgentToolResult> results) {
        List<AgentState.Pending> needsUser = new ArrayList<>();
        for (int i = 0; i < calls.size(); i++) {
            AssistantMessage.ToolCall call = calls.get(i);
            AgentToolResult result = results.get(i);
            if (result.needsUser()) {
                needsUser.add(pendingFrom(call, result));
                continue;
            }

            state.chargeToolCall();
            state.recordToolResult(call, result);
            recordArtifacts(state, result);
            sessionManager.appendTool(state.getSessionId(), state.getTaskId(),
                    call.id(), call.name(), serialize(result));
        }
        return needsUser;
    }

    /**
     * Writes the user's answers as tool responses, so the calls the run paused
     * on now have their replies.
     *
     * <p>Approvals are not handled here. Nothing is written for them, so those
     * calls still have no response and the resumed batch runs them with their
     * grants.</p>
     */
    public void recordAnswers(AgentState state, Map<String, String> answers) {
        for (AgentState.Pending pending : state.getPendingInteractions()) {
            if (pending.kind() != AgentState.Pending.Kind.ASK_USER) {
                continue;
            }
            String answer = answers.get(pending.toolCallId());
            AgentToolResult result = AgentToolResult.success(
                    pending.toolName(),
                    "User input received",
                    Map.of("userInput", answer == null ? "" : answer));
            sessionManager.appendTool(state.getSessionId(), state.getTaskId(),
                    pending.toolCallId(), pending.toolName(), serialize(result));
        }
    }

    private AgentState.Pending pendingFrom(AssistantMessage.ToolCall call,
                                           AgentToolResult result) {
        if (result.getData().containsKey(AgentToolGateway.APPROVAL)) {
            return AgentState.Pending.approval(call.id(), result.getToolName());
        }
        return AgentState.Pending.askUser(call.id(), result.getToolName());
    }

    /**
     * Keeps a reference to what the call produced. The chain carries it too,
     * but this survives the tool result being compacted away.
     *
     * <p>{@code persisted} is the tool's own claim that it created something
     * durable, not merely touched one — document_read returns a documentId too.</p>
     */
    private void recordArtifacts(AgentState state, AgentToolResult result) {
        Map<String, Object> data = result.getData();
        Object documentId = data.get("documentId");
        if (documentId != null && Boolean.TRUE.equals(data.get("persisted"))) {
            AgentState.Artifact artifact = new AgentState.Artifact(
                    "documentId",
                    String.valueOf(documentId),
                    String.valueOf(data.getOrDefault("title", documentId)));
            state.recordArtifact(artifact);
        }
    }

    private String serialize(AgentToolResult result) {
        try {
            return objectMapper.writeValueAsString(result);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize tool result", e);
        }
    }
}
