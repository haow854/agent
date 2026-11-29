package com.javaee.agentservice.tool;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.victools.jsonschema.generator.Option;
import com.github.victools.jsonschema.generator.OptionPreset;
import com.github.victools.jsonschema.generator.SchemaGenerator;
import com.github.victools.jsonschema.generator.SchemaGeneratorConfigBuilder;
import com.github.victools.jsonschema.generator.SchemaVersion;
import com.github.victools.jsonschema.generator.impl.PropertySortUtils;
import com.github.victools.jsonschema.module.jackson.JacksonModule;
import com.github.victools.jsonschema.module.jackson.JacksonOption;
import com.github.victools.jsonschema.module.jakarta.validation.JakartaValidationModule;
import com.github.victools.jsonschema.module.jakarta.validation.JakartaValidationOption;
import com.javaee.agentservice.context.ModelToolDefinition;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Central catalog for every tool the Agent planner is allowed to use, and the
 * one place that catalog is rendered into model-facing schemas.
 *
 * <p>Holds no knowledge of any particular tool: Spring hands it every
 * {@link AgentTool} bean and it indexes them. Adding a tool is a new class, and
 * this file never changes.</p>
 *
 * <p>Sorted by name so the catalog — and therefore the tool list the model is
 * given — is the same on every start. Bean discovery order is not.</p>
 */
@Component
public class AgentToolRegistry {

    /**
     * 参数 record 的 Schema：描述取 {@code @JsonPropertyDescription}，参数名和枚举值取
     * {@code @JsonProperty}，必填和范围取校验注解。
     */
    private static final SchemaGenerator SCHEMAS;
    private static final ObjectMapper JSON = new ObjectMapper();

    static {
        SchemaGeneratorConfigBuilder config =
                new SchemaGeneratorConfigBuilder(SchemaVersion.DRAFT_2020_12, OptionPreset.PLAIN_JSON)
                        .with(new JacksonModule(JacksonOption.FLATTENED_ENUMS_FROM_JSONPROPERTY))
                        .with(new JakartaValidationModule(JakartaValidationOption.NOT_NULLABLE_FIELD_IS_REQUIRED))
                        .with(Option.FORBIDDEN_ADDITIONAL_PROPERTIES_BY_DEFAULT)
                        .without(Option.SCHEMA_VERSION_INDICATOR);
        // 参数按 record 里声明的顺序列出（默认按字母排），必填的写在前面
        config.forTypesInGeneral().withPropertySorter(PropertySortUtils.SORT_PROPERTIES_FIELDS_BEFORE_METHODS);
        SCHEMAS = new SchemaGenerator(config.build());
    }

    private final Map<String, AgentToolDefinition> definitions = new LinkedHashMap<>();
    private final Map<String, AgentTool<?>> tools = new LinkedHashMap<>();

    public AgentToolRegistry(List<AgentTool<?>> discovered) {
        List<AgentTool<?>> ordered = new ArrayList<>(discovered);
        ordered.sort(Comparator.comparing(tool -> tool.definition().getName()));
        for (AgentTool<?> tool : ordered) {
            AgentToolDefinition definition = tool.definition();
            String name = definition.getName();
            if (definitions.put(name, definition) != null) {
                throw new IllegalStateException("duplicate agent tool: " + name);
            }
            tools.put(name, tool);
        }
    }

    public AgentToolDefinition get(String name) {
        return definitions.get(name);
    }

    public List<AgentToolDefinition> list() {
        return new ArrayList<>(definitions.values());
    }

    /**
     * The bean that runs this tool, or null if no tool goes by that name.
     * 参数类型由网关按定义里的 {@code argsType} 转好再传入，所以这里按 Object 交出。
     */
    @SuppressWarnings("unchecked")
    public AgentTool<Object> tool(String name) {
        return (AgentTool<Object>) tools.get(name);
    }

    public List<ModelToolDefinition> modelTools() {
        return modelTools(null);
    }

    /**
     * Builds the model-facing schemas for a named subset of the catalog.
     *
     * <p>A resumed run passes the set frozen when it started. Offering it
     * whatever the catalog holds today would let a tool disappear mid-run, and
     * the chain already references calls the model would then have no schema
     * for.</p>
     *
     * <p>Only what the model has to act on crosses over. Whether the server will
     * demand approval is not sent: it enforces that either way, so on the
     * model's side it is a paragraph of tokens per tool that can only invite
     * second-guessing.</p>
     *
     * @param names tools to expose, or null for the whole catalog
     */
    public List<ModelToolDefinition> modelTools(Collection<String> names) {
        List<ModelToolDefinition> modelTools = new ArrayList<>();
        for (AgentToolDefinition definition : definitions.values()) {
            if (names != null && !names.contains(definition.getName())) {
                continue;
            }
            modelTools.add(new ModelToolDefinition(
                    definition.getName(),
                    definition.getDescription(),
                    JSON.convertValue(SCHEMAS.generateSchema(definition.getArgsType()),
                            new TypeReference<LinkedHashMap<String, Object>>() { })));
        }
        return modelTools;
    }

    /** Names of every tool a run may be given, in catalog order. */
    public List<String> selectableToolNames() {
        return definitions.values().stream()
                .map(AgentToolDefinition::getName)
                .toList();
    }
}
