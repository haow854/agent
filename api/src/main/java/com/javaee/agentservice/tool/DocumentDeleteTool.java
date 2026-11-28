package com.javaee.agentservice.tool;

import com.javaee.agentservice.model.AgentState;
import com.javaee.agentservice.model.AgentToolResult;
import com.javaee.documentservice.service.DocumentService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 永久删除一篇业务文档。
 *
 * <p>危险操作：走到这里时，用户已经批准过这次调用，所以直接调文档服务，不再走确认流程。</p>
 */
@Component
public class DocumentDeleteTool implements AgentTool {

    @Autowired
    private DocumentService documentService;

    @Override
    public AgentToolDefinition definition() {
        return AgentToolDefinition.tool("document_delete")
                .desc("永久删除指定业务文档及其文件。只有文档所有者能删。")
                .requiresApproval()
                .required("documentId", Param.string("业务文档ID，必填"))
                .build();
    }

    @Override
    public AgentToolResult execute(Map<String, Object> params, AgentState state) {
        String documentId = ToolArgs.require(params, "documentId");
        documentService.delete(documentId, state.getUserId());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("documentId", documentId);
        data.put("status", "deleted");
        return AgentToolResult.success(
                "document_delete", "业务文档已永久删除: " + documentId, data);
    }
}
