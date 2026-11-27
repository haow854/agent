package com.javaee.agentservice.agentloop;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.javaee.agentservice.model.AgentState;
import com.javaee.agentservice.model.AgentToolResult;
import com.javaee.agentservice.tool.AgentToolDefinition;
import com.javaee.agentservice.tool.AgentToolRegistry;
import com.javaee.agentservice.tool.Param;
import com.javaee.agentservice.context.AssistantMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Server-owned validation, approval and dispatch for one model tool call.
 *
 * <p>Arguments arrive from the model and are treated as untrusted input:
 * checked against the declared schema before anything is dispatched.</p>
 */
@Component
public class AgentToolGateway {

    /** 审批挑战的标记：要用户处理的结果里有它就是在等审批，没有就是在等用户回答。 */
    public static final String APPROVAL = "approvalRequired";

    @Autowired
    private AgentToolRegistry toolRegistry;
    @Autowired
    private ObjectMapper objectMapper;

    @Value("${ai.agent.max-tool-result-chars:24000}")
    private int maxToolResultChars = 24000;

    /** @param approved 用户批准过这次调用（按调用 id） */
    public AgentToolResult execute(AssistantMessage.ToolCall call,
                                   AgentState state,
                                   boolean approved) {
        String toolName = call.name();
        AgentToolDefinition definition = toolRegistry.get(toolName);
        if (definition == null) {
            return AgentToolResult.error(toolName, "Unknown tool: " + toolName);
        }
        if (!state.getConfig().availableTools().contains(toolName)) {
            return AgentToolResult.error(toolName,
                    "Tool is not available to this run: " + toolName);
        }

        try {
            Map<String, Object> params = parseArguments(call.arguments());
            applyServerDefaults(definition, params);

            AgentToolResult invalid = validationError(definition, params);
            if (invalid != null) {
                return invalid;
            }

            AgentToolResult outOfScope = scopeError(toolName, params, state);
            if (outOfScope != null) {
                return outOfScope;
            }

            AgentToolResult challenge = approvalChallenge(definition, approved);
            if (challenge != null) {
                return challenge;
            }

            // 报错就作为结果交给模型，不在这里重跑：多数错误重跑一遍还是一样，模型看了错误自己改
            AgentToolResult result = toolRegistry.tool(toolName).execute(params, state);
            capResult(result);
            return result;
        } catch (Exception e) {
            return AgentToolResult.error(toolName, e.getMessage());
        }
    }

    /**
     * Holds one tool result to a bounded number of characters.
     *
     * <p>A result goes on the message chain and stays there, resent with every
     * later turn of the run, so an unbounded one is not one large turn but a
     * cost paid again on each of them. Every tool that can produce a lot of text
     * bounds itself — a document read returns a window, a search returns
     * chapters — and this is the floor under all of them, including tools that
     * have not been written yet.</p>
     *
     * <p>Spends a single budget across the result in order rather than capping
     * each value on its own: twenty passages under a per-value cap are still
     * twenty times that cap. What the budget does not reach is replaced by a
     * marker, so the model reads a result that says it was cut rather than one
     * that silently ends early.</p>
     */
    private void capResult(AgentToolResult result) {
        Map<String, Object> data = result.getData();
        if (data.isEmpty()) {
            return;
        }
        CharBudget budget = new CharBudget(maxToolResultChars);
        Map<String, Object> capped = new LinkedHashMap<>();
        data.forEach((key, value) -> {
            Object kept = budget.keepWhatFits(value);
            if (kept != null) {
                capped.put(key, kept);
            }
        });
        if (budget.spent()) {
            capped.put("truncated", true);
        }
        result.setData(capped);
    }

    private Map<String, Object> parseArguments(String arguments) throws Exception {
        if (arguments == null || arguments.isBlank()) {
            return new LinkedHashMap<>();
        }
        return objectMapper.readValue(
                arguments, new TypeReference<LinkedHashMap<String, Object>>() { });
    }

    private void applyServerDefaults(
            AgentToolDefinition definition, Map<String, Object> params) {
        for (Param parameter : definition.getParameterSchema().values()) {
            if (parameter.getDefaultValue() != null) {
                params.putIfAbsent(parameter.getName(), parameter.getDefaultValue());
            }
        }
    }

    /**
     * Checks the arguments against the declared schema.
     *
     * <p>Knows no tool by name. It used to carry one exception — file-delete's
     * two interchangeable targets — which is gone now that the tool addresses
     * a document and nothing else.</p>
     */
    private AgentToolResult validationError(AgentToolDefinition definition,
                                            Map<String, Object> params) {
        List<String> missing = definition.getParameterSchema().values().stream()
                .filter(Param::isRequired)
                .filter(parameter -> isMissing(params.get(parameter.getName())))
                .map(Param::getName)
                .toList();

        Map<String, String> invalid = new LinkedHashMap<>();
        for (Param parameter : definition.getParameterSchema().values()) {
            Object value = params.get(parameter.getName());
            if (isMissing(value)) {
                continue;
            }
            if (!typeMatches(value, parameter.getType())) {
                invalid.put(parameter.getName(), "expected " + parameter.getType());
            } else if (parameter.getAllowedValues() != null
                    && !parameter.getAllowedValues().contains(value)
                    && !parameter.getAllowedValues().contains(value.toString())) {
                invalid.put(parameter.getName(),
                        "allowed values: " + parameter.getAllowedValues());
            } else if (!numberInRange(value, parameter)) {
                invalid.put(parameter.getName(), "value is outside the allowed range");
            }
        }

        if (missing.isEmpty() && invalid.isEmpty()) {
            return null;
        }
        AgentToolResult result = AgentToolResult.error(definition.getName(),
                "Invalid tool arguments. missing=" + missing + ", invalid=" + invalid);
        result.setData(Map.of(
                "missingParameters", missing,
                "invalidParameters", invalid
        ));
        return result;
    }

    private AgentToolResult scopeError(String toolName,
                                       Map<String, Object> params,
                                       AgentState state) {
        if (!"current".equals(state.getConfig().workspace())) {
            return null;
        }
        Object documentId = params.get("documentId");
        if (documentId == null
                || String.valueOf(documentId).equals(state.getConfig().documentId())) {
            return null;
        }
        return AgentToolResult.error(toolName, "This run is scoped to document "
                + state.getConfig().documentId() + " and may not touch "
                + documentId + ". Ask the user to attach that document first.");
    }

    /**
     * 要审批而还没批准的调用，返回挑战让运行停下等用户；其余返回 null，照常执行。
     *
     * <p>批准按调用 id 认：续接时执行的就是停下时记在会话记录里的那次调用，参数不会变。</p>
     */
    private AgentToolResult approvalChallenge(AgentToolDefinition definition, boolean approved) {
        if (!definition.isRequiresApproval() || approved) {
            return null;
        }
        return AgentToolResult.actionRequired(definition.getName(),
                "User approval is required before executing this tool", Map.of(APPROVAL, true));
    }

    private boolean typeMatches(Object value, String type) {
        return switch (type == null ? "string" : type) {
            case "integer" -> value instanceof Number
                    || value.toString().matches("^-?\\d+$");
            case "boolean" -> value instanceof Boolean
                    || "true".equalsIgnoreCase(value.toString())
                    || "false".equalsIgnoreCase(value.toString());
            default -> true;
        };
    }

    private boolean numberInRange(Object value, Param parameter) {
        if (!"integer".equals(parameter.getType())) {
            return true;
        }
        long number;
        try {
            number = Long.parseLong(value.toString());
        } catch (NumberFormatException e) {
            return false;
        }
        return (parameter.getMinValue() == null
                || number >= parameter.getMinValue().longValue())
                && (parameter.getMaxValue() == null
                || number <= parameter.getMaxValue().longValue());
    }

    private boolean isMissing(Object value) {
        return value == null || value.toString().isBlank()
                || "null".equalsIgnoreCase(value.toString());
    }

    /**
     * A character allowance spent across one result, in the order its values are
     * walked. Mutable and single-use: one is made per result and thrown away.
     */
    private static final class CharBudget {

        /** Truncation mark; recognisable to the model as not part of the content. */
        private static final String CUT = "…[truncated]";

        private int remaining;

        CharBudget(int chars) {
            this.remaining = chars;
        }

        boolean spent() {
            return remaining <= 0;
        }

        /**
         * @return what fits of {@code value}, or null once the allowance is gone
         *         and the caller should leave the entry out. Marking each dropped
         *         value instead would put the marker itself inside the allowance
         *         — twenty passages of two fields is forty marks, which is most
         *         of a small allowance spent saying nothing.
         */
        Object keepWhatFits(Object value) {
            if (spent()) {
                return null;
            }
            if (value instanceof String text) {
                return keepWhatFitsOf(text);
            }
            if (value instanceof Map<?, ?> map) {
                Map<String, Object> kept = new LinkedHashMap<>();
                map.forEach((key, item) -> {
                    Object entry = keepWhatFits(item);
                    if (entry != null) {
                        kept.put(String.valueOf(key), entry);
                    }
                });
                return kept;
            }
            if (value instanceof List<?> list) {
                List<Object> kept = new ArrayList<>(list.size());
                for (Object item : list) {
                    Object entry = keepWhatFits(item);
                    if (entry == null) {
                        break;
                    }
                    kept.add(entry);
                }
                return kept;
            }
            // Scalars are not charged for: a number or a flag cannot be what
            // makes a result large.
            return value;
        }

        private String keepWhatFitsOf(String text) {
            if (text.length() <= remaining) {
                remaining -= text.length();
                return text;
            }
            // Cut short of a character stored as two, so it does not come apart.
            int end = remaining;
            if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) {
                end--;
            }
            String kept = text.substring(0, end);
            remaining = 0;
            return kept + CUT;
        }
    }
}
