package com.javaee.agentservice.tool;

import com.javaee.agentservice.model.AgentState;
import com.javaee.agentservice.model.AgentToolResult;
import com.javaee.documentservice.dto.DocumentCreateDTO;
import com.javaee.documentservice.service.DocumentService;
import com.javaee.documentservice.vo.DocumentVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DocumentCreateToolTest {

    private final DocumentService documentService = mock(DocumentService.class);
    private final DocumentCreateTool tool = new DocumentCreateTool();

    @BeforeEach
    void inject() {
        ReflectionTestUtils.setField(tool, "documentService", documentService);
        when(documentService.create(any(), anyLong())).thenReturn(vo("doc-1"));
    }

    /**
     * 产出的是正式文档，所以给回去的是 documentId——document_read 认的就是它。
     * data 里没有 fileId：这条路上不存在文件仓库里的原件。
     */
    @Test
    void createsARealDocumentAndHandsBackItsId() {
        AgentToolResult result = tool.execute(Map.of(
                "title", "周报", "content", "# 本周\n\n做完了。"), state());

        assertThat(result.getStatus()).isEqualTo("success");
        assertThat(result.getData())
                .containsEntry("title", "周报")
                .containsEntry("persisted", true)
                .containsEntry("documentId", "doc-1")
                .doesNotContainKey("fileId");

        ArgumentCaptor<DocumentCreateDTO> dto =
                ArgumentCaptor.forClass(DocumentCreateDTO.class);
        verify(documentService).create(dto.capture(), anyLong());
        assertThat(dto.getValue().getContent()).isEqualTo("# 本周\n\n做完了。");
    }

    /** 标题落在文档列表和标签页里，换行会把那一行显示撑坏。 */
    @Test
    void flattensTheTitleOntoOneLine() {
        AgentToolResult result = tool.execute(Map.of(
                "title", "第一行\n第二行", "content", "正文"), state());

        assertThat(result.getData()).containsEntry("title", "第一行 第二行");
    }

    private DocumentVO vo(String id) {
        DocumentVO created = new DocumentVO();
        created.setId(id);
        return created;
    }

    private AgentState state() {
        return AgentState.create("task-1", "session-1", 7L,
                new AgentState.RunConfig(
                        "写份周报", "test-model", "system prompt",
                        List.of("document_create"), null, "all", "<workspace>", "", 6, 8),
                0L);
    }
}
