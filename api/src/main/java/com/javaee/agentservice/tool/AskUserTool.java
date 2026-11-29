package com.javaee.agentservice.tool;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.javaee.agentservice.model.AgentState;
import com.javaee.agentservice.model.AgentToolResult;
import jakarta.validation.constraints.NotBlank;
import org.springframework.stereotype.Component;

/**
 * Stops the run to ask the user something.
 *
 * <p>Returns {@code needsAnswer} rather than a result: the runner records the
 * call as pending, pauses, and writes the user's reply back as this call's tool
 * response when the task is continued. The question and options reach the user
 * from the call's own arguments.</p>
 */
@Component
public class AskUserTool implements AgentTool<AskUserArgs> {

    @Override
    public AgentToolDefinition definition() {
        return AgentToolDefinition.tool("ask_user")
                .desc("向用户提问并暂停任务，等用户回答后继续。只在两种情况下用："
                        + "缺少必需又推断不出的信息；几种理解差别很大且猜错代价高（如删除对象不能唯一确定）。"
                        + "能按最合理的理解做的，直接做。一次问完，尽量给出候选项。")
                .args(AskUserArgs.class)
                .readOnly()
                .build();
    }

    @Override
    public AgentToolResult execute(AskUserArgs args, AgentState state) {
        return AgentToolResult.needsAnswer("ask_user");
    }
}

/** 工具本身不读这些参数：前端从调用参数里取问题和候选项给用户看。 */
record AskUserArgs(
        @JsonPropertyDescription("需要向用户澄清的问题") @NotBlank String question,
        @JsonPropertyDescription("本次缺失的字段名，逗号分隔，可选") String missingFields,
        @JsonPropertyDescription("可供用户选择的候选项，分号分隔，可选") String options) {
}
