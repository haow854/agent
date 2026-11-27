package com.javaee.agentservice.agentloop;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.javaee.agentservice.context.AssistantMessage;
import com.javaee.agentservice.context.ChatMessage;
import com.javaee.agentservice.llm.LlmClient;
import com.javaee.agentservice.context.SystemMessage;
import com.javaee.agentservice.context.ToolMessage;
import com.javaee.agentservice.context.UserMessage;
import com.javaee.agentservice.model.AgentState;
import com.javaee.agentservice.model.AgentToolResult;
import com.javaee.agentservice.tool.AgentToolRegistry;
import com.javaee.agentservice.context.PromptEngineeringService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
public class SubAgentLoop {

    private static final Logger log = LoggerFactory.getLogger(SubAgentLoop.class);

    private static final String DROPPED = "[已读取，要点见后续回复]";

    @Autowired
    private LlmClient modelClient;
    @Autowired
    private PromptEngineeringService prompts;
    @Autowired
    private AgentToolRegistry toolRegistry;
    @Autowired
    private AgentToolGateway toolGateway;
    @Autowired
    private ObjectMapper objectMapper;

    @Value("${ai.agent.subagent.max-rounds:8}")
    private int maxRounds = 8;

    public record Result(String answer, int rounds, int toolCallsUsed, boolean truncated) {
    }

    public Result run(AgentState parent,
                      String subRunId,
                      String instruction,
                      List<String> tools,
                      int toolCallBudget) {
        AgentState state = subState(parent, subRunId, instruction, tools, toolCallBudget);
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(new SystemMessage(prompts.subagentSystemPrompt()));
        messages.add(new UserMessage(instruction));

        int toolCallsUsed = 0;
        boolean forced = false;
        String lastText = "";
        int latestBatchStart = messages.size();

        for (int round = 1; round <= maxRounds; round++) {
            boolean noMoreTools = round == maxRounds || toolCallsUsed >= toolCallBudget;
            forced |= noMoreTools;
            if (noMoreTools) {
                messages.add(new UserMessage(prompts.subagentBudgetSpent()));
            }
            dropConsumedToolResults(messages, latestBatchStart);

            AssistantMessage assistant = modelClient.complete(
                    state.getConfig().model(), messages,
                    noMoreTools ? List.of() : toolRegistry.modelTools(tools)).message();
            messages.add(assistant);

            if (!assistant.content().isBlank()) {
                lastText = assistant.content();
            }
            if (!assistant.hasToolCalls()) {
                return new Result(lastText, round, toolCallsUsed, forced);
            }

            // 一批调用全部回应：协议要求每个调用都有结果。预算在下一轮开头判断，
            // 最多超出一批。
            latestBatchStart = messages.size();
            for (AssistantMessage.ToolCall call : assistant.toolCalls()) {
                AgentToolResult result = toolGateway.execute(call, state, false);
                toolCallsUsed++;
                messages.add(new ToolMessage(call.id(), objectMapper.valueToTree(result).toString()));
            }
        }

        log.warn("子检索未在 {} 轮内收敛: subRunId={}", maxRounds, subRunId);
        return new Result(lastText, maxRounds, toolCallsUsed, true);
    }

    private AgentState subState(AgentState parent,
                                String subRunId,
                                String goal,
                                List<String> tools,
                                int toolCallBudget) {
        AgentState.RunConfig parentConfig = parent.getConfig();
        AgentState.RunConfig config = new AgentState.RunConfig(
                goal,
                parentConfig.model(),
                prompts.subagentSystemPrompt(),
                tools,
                parentConfig.documentId(),
                parentConfig.workspace(),
                "",
                "",
                maxRounds,
                Math.max(1, toolCallBudget));
        return AgentState.create(
                parent.getTaskId() + "#" + subRunId,
                parent.getSessionId(),
                parent.getUserId(),
                config,
                System.currentTimeMillis());
    }

    private void dropConsumedToolResults(List<ChatMessage> messages, int latestBatchStart) {
        for (int i = 0; i < latestBatchStart; i++) {
            if (messages.get(i) instanceof ToolMessage consumed) {
                messages.set(i, new ToolMessage(consumed.toolCallId(), DROPPED));
            }
        }
    }
}
