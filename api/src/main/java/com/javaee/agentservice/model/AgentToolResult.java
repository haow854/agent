package com.javaee.agentservice.model;

import lombok.Data;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Normalized result returned by every Agent tool.
 */
@Data
public class AgentToolResult {

    private String toolName;
    private String status;
    private String message;
    private long startedAt;
    private long finishedAt;
    private long durationMs;
    private Map<String, Object> data = new LinkedHashMap<>();

    public static AgentToolResult success(String toolName, String message, Map<String, Object> data) {
        AgentToolResult result = new AgentToolResult();
        result.setToolName(toolName);
        result.setStatus("success");
        result.setMessage(message);
        result.setData(data);
        return result;
    }

    public static AgentToolResult actionRequired(String toolName, String message, Map<String, Object> data) {
        AgentToolResult result = success(toolName, message, data);
        result.setStatus("action_required");
        return result;
    }

    public static AgentToolResult error(String toolName, String message) {
        AgentToolResult result = new AgentToolResult();
        result.setToolName(toolName);
        result.setStatus("error");
        result.setMessage(message);
        return result;
    }

    /** 要用户审批或回答才能往下走。不叫 isXxx：那样 Jackson 会把它当字段写进结果。 */
    public boolean needsUser() {
        return "action_required".equals(status);
    }

    /** 工具报错了。不叫 isXxx，理由同上。 */
    public boolean failed() {
        return "error".equals(status);
    }

    public void setData(Map<String, Object> data) {
        this.data = data != null ? new LinkedHashMap<>(data) : new LinkedHashMap<>();
    }
}
