package com.javaee.agentservice.tool;

import com.javaee.agentservice.context.ModelToolDefinition;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Guards the catalog against a tool going missing.
 *
 * <p>Every tool is a bean now, so a class that loses its {@code @Component} — or
 * never gets one — simply stops existing, with nothing in the registry left to
 * disagree with. This is the check that notices.</p>
 */
@SpringBootTest
class AgentToolCatalogTest {

    @Autowired
    private AgentToolRegistry registry;

    @Test
    void discoversEveryToolAndGivesEachOneABean() {
        assertThat(registry.list()).extracting(AgentToolDefinition::getName)
                .containsExactly(
                        "ask_user",
                        "document_create",
                        "document_delete",
                        "document_list",
                        "document_read",
                        "document_restore",
                        "document_version_list",
                        "forget",
                        "remember",
                        "replace_text",
                        "subagent",
                        "text_analyze",
                        "tool_result_read",
                        "web_fetch",
                        "web_search");

        assertThat(registry.list())
                .allSatisfy(definition ->
                        assertThat(registry.tool(definition.getName())).isNotNull());
    }

    /**
     * Pins the whole approval set rather than the two members it has today, so a
     * tool added without {@code requiresApproval()} fails here instead of
     * shipping. Declaring the flag on the tool keeps adding one to a single edit;
     * this is what stops that edit from silently being the wrong one.
     */
    @Test
    void namesEveryToolTheServerWillStopAndAskAbout() {
        assertThat(registry.list())
                .filteredOn(AgentToolDefinition::isRequiresApproval)
                .extracting(AgentToolDefinition::getName)
                .containsExactly("document_delete", "document_restore");
    }

    /**
     * 只读的工具同一轮里一起跑，其余按顺序一个一个跑。把整个集合钉住：一个会改动内容的工具
     * 被误标成只读，会和写操作同时执行。
     */
    @Test
    void namesEveryToolThatRunsAlongsideOtherReads() {
        assertThat(registry.list())
                .filteredOn(AgentToolDefinition::isReadOnly)
                .extracting(AgentToolDefinition::getName)
                .containsExactly("ask_user", "document_list", "document_read", "document_version_list",
                        "subagent", "text_analyze", "tool_result_read", "web_fetch", "web_search");
    }

    /** 参数的范围和枚举值来自各个工具自己的参数 record。 */
    @SuppressWarnings("unchecked")
    @Test
    void takesRangesAndEnumsFromEachToolsOwnRecord() {
        Map<String, Object> list = registry.modelTools(List.of("document_list")).get(0).parameters();
        Map<String, Object> limit =
                ((Map<String, Map<String, Object>>) list.get("properties")).get("limit");
        assertThat(limit.get("minimum")).hasToString("1");
        assertThat(limit.get("maximum")).hasToString("50");
        assertThat(list).doesNotContainKey("required");

        Map<String, Object> remember = registry.modelTools(List.of("remember")).get(0).parameters();
        assertThat(((Map<String, Map<String, Object>>) remember.get("properties")).get("type"))
                .containsEntry("enum", List.of("preference", "constraint", "project", "reference"));
    }

    /**
     * A tool is named the same everywhere. There used to be an internal name
     * and a model-facing one, mapped back and forth on every call because the
     * catalog spelt its names with a character the function-name grammar
     * rejects.
     */
    @Test
    void offersEveryToolUnderTheNameTheCatalogGivesIt() {
        assertThat(registry.modelTools()).extracting(ModelToolDefinition::name)
                .containsExactlyElementsOf(
                        registry.list().stream().map(AgentToolDefinition::getName).toList());
    }

    /**
     * The model is told what a tool does, not how the server classifies it:
     * risk level and approval policy are enforced here whatever the model
     * believes about them.
     */
    @Test
    void keepsTheServersOwnClassificationOutOfWhatTheModelReads() {
        assertThat(registry.modelTools()).extracting(ModelToolDefinition::description)
                .allSatisfy(description -> assertThat(description)
                        .doesNotContain("风险等级")
                        .doesNotContain("危险操作"));
    }

    /** record 参数的工具：Schema 从 record 生成，描述、必填和范围都来自字段上的注解。 */
    @SuppressWarnings("unchecked")
    @Test
    void generatesTheSchemaOfARecordToolFromItsAnnotations() {
        Map<String, Object> schema = registry.modelTools(List.of("document_read")).get(0).parameters();

        assertThat(schema).containsEntry("type", "object")
                .containsEntry("additionalProperties", false)
                .containsEntry("required", List.of("documentId"));
        Map<String, Map<String, Object>> properties =
                (Map<String, Map<String, Object>>) schema.get("properties");
        assertThat(properties).containsOnlyKeys("documentId", "offset", "limit");
        assertThat(properties.get("documentId"))
                .containsEntry("type", "string").containsEntry("description", "业务文档ID");
        assertThat(properties.get("offset")).containsEntry("type", "integer");
        assertThat(properties.get("offset").get("minimum")).hasToString("1");
    }

    @SuppressWarnings("unchecked")
    @Test
    void mapsTheCatalogToToolSchemasTheModelCanBeGiven() {
        List<ModelToolDefinition> tools = registry.modelTools();

        assertThat(tools).extracting(ModelToolDefinition::name)
                .contains("replace_text", "document_create");

        ModelToolDefinition replaceText = tools.stream()
                .filter(tool -> "replace_text".equals(tool.name()))
                .findFirst()
                .orElseThrow();
        assertThat(replaceText.parameters()).containsEntry("type", "object")
                .containsEntry("additionalProperties", false);
        assertThat((List<String>) replaceText.parameters().get("required"))
                .contains("documentId", "old", "new");
        Map<String, Object> properties =
                (Map<String, Object>) replaceText.parameters().get("properties");
        assertThat(properties).containsKeys("documentId", "old", "new").doesNotContainKey("_plan");
    }
}
