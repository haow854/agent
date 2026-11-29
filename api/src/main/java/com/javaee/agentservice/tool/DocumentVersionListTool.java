package com.javaee.agentservice.tool;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.javaee.agentservice.model.AgentState;
import com.javaee.agentservice.model.AgentToolResult;
import com.javaee.documentservice.entity.DocumentVersion;
import com.javaee.documentservice.service.DocumentService;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lists the versions a document has, so a later call can name one.
 *
 * <p>Versions are the document's own, not the storage object's. What a user
 * means by an earlier version is a numbered revision of the document they were
 * editing, and that is what restoring one has to put back.</p>
 */
@Component
public class DocumentVersionListTool implements AgentTool<DocumentVersionListArgs> {

    @Autowired
    private DocumentService documentService;

    @Override
    public AgentToolDefinition definition() {
        return AgentToolDefinition.tool("document_version_list")
                .desc("列出业务文档的历史版本，返回版本号、修改说明和摘要，不返回正文。"
                        + "用于在恢复某一版之前确定版本号。")
                .args(DocumentVersionListArgs.class)
                .readOnly()
                .build();
    }

    /**
     * Returns a description of each version and not its text.
     *
     * <p>Every version carries a full copy of the document. Listing ten of them
     * verbatim would put ten documents on the message chain, where the current
     * run's turns cannot be trimmed — and the model needs none of it to pick a
     * version number. The summary stored with each version is enough to tell
     * them apart, and reading it costs no trip to the object store.</p>
     */
    @Override
    public AgentToolResult execute(DocumentVersionListArgs args, AgentState state) {
        String documentId = args.documentId();
        List<DocumentVersion> versions =
                documentService.getVersions(documentId, state.getUserId());

        List<Map<String, Object>> listed = versions.stream()
                .map(this::describe)
                .toList();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("documentId", documentId);
        data.put("versionCount", listed.size());
        data.put("versions", listed);
        return AgentToolResult.success(
                "document_version_list", "文档版本查询完成: " + documentId, data);
    }

    private Map<String, Object> describe(DocumentVersion version) {
        Map<String, Object> described = new LinkedHashMap<>();
        described.put("versionNumber", version.getVersionNumber());
        described.put("title", version.getTitle());
        described.put("changeLog", version.getChangeLog());
        described.put("createdBy", version.getCreatedBy());
        described.put("createTime", version.getCreateTime());
        described.put("summary", version.getSummary());
        return described;
    }
}

record DocumentVersionListArgs(
        @JsonPropertyDescription("业务文档ID") @NotBlank String documentId) {
}
