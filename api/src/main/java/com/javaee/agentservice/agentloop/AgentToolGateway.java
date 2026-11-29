package com.javaee.agentservice.agentloop;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.javaee.agentservice.model.AgentState;
import com.javaee.agentservice.model.AgentToolResult;
import com.javaee.agentservice.tool.AgentToolDefinition;
import com.javaee.agentservice.tool.AgentToolRegistry;
import com.javaee.agentservice.context.AssistantMessage;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.hibernate.validator.HibernateValidator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Server-owned validation, approval and dispatch for one model tool call.
 *
 * <p>Arguments arrive from the model and are treated as untrusted input:
 * turned into the tool's parameter record and checked against its annotations
 * before anything is dispatched.</p>
 */
@Component
public class AgentToolGateway {

    @Autowired
    private AgentToolRegistry toolRegistry;
    @Autowired
    private ObjectMapper objectMapper;

    /** 报错固定用中文，和工具描述同一种语言，不随服务器的语言环境变 */
    private final Validator validator = Validation.byProvider(HibernateValidator.class)
            .configure()
            .defaultLocale(Locale.SIMPLIFIED_CHINESE)
            .buildValidatorFactory()
            .getValidator();

    @Value("${ai.agent.max-tool-result-chars}")
    private int maxToolResultChars;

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

            // 转成工具的参数 record，再按字段上的注解校验
            Object args;
            try {
                args = objectMapper.convertValue(params, definition.getArgsType());
            } catch (IllegalArgumentException e) {
                // 类型对不上（数字写成了别的、不在枚举里的值）：Jackson 的原文太长，只告诉模型是哪个参数
                String field = e.getCause() instanceof JsonMappingException mapping && !mapping.getPath().isEmpty()
                        ? mapping.getPath().get(0).getFieldName()
                        : "参数";
                return AgentToolResult.error(toolName, "参数不对：" + field + " 的类型或取值不对");
            }
            Set<ConstraintViolation<Object>> violations = validator.validate(args);
            if (!violations.isEmpty()) {
                return AgentToolResult.error(toolName, "参数不对：" + violations.stream()
                        .map(violation -> violation.getPropertyPath() + " " + violation.getMessage())
                        .sorted()
                        .collect(Collectors.joining("；")));
            }

            AgentToolResult outOfScope = scopeError(toolName, params, state);
            if (outOfScope != null) {
                return outOfScope;
            }

            // 要审批而还没批准：不执行，运行停下等用户。批准按调用 id 认，
            // 续接时执行的就是停下时记在会话记录里的那次调用，参数不会变
            if (definition.isRequiresApproval() && !approved) {
                return AgentToolResult.needsApproval(toolName);
            }

            // 报错就作为结果交给模型，不在这里重跑：多数错误重跑一遍还是一样，模型看了错误自己改
            AgentToolResult result = toolRegistry.tool(toolName).execute(args, state);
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
