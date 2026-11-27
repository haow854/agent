package com.javaee.agentservice.controller;

import com.javaee.agentservice.model.AgentTaskResponse;
import com.javaee.agentservice.task.AgentTaskService;
import com.javaee.common.exception.GlobalExceptionHandler;
import com.javaee.common.security.RequestUserContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.hamcrest.Matchers.hasSize;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TaskControllerTest {

    private MockMvc mockMvc;
    private AgentTaskService agentTaskService;
    private RequestUserContext requestUserContext;

    @BeforeEach
    void setUp() {
        TaskController controller = new TaskController();
        agentTaskService = mock(AgentTaskService.class);
        requestUserContext = mock(RequestUserContext.class);
        when(requestUserContext.getRequiredUserId()).thenReturn(1L);

        ReflectionTestUtils.setField(controller, "agentTaskService", agentTaskService);
        ReflectionTestUtils.setField(controller, "requestUserContext", requestUserContext);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void aUserListsTheirOwnTasksWhateverUserIdTheyPass() throws Exception {
        when(agentTaskService.listTasks(1L)).thenReturn(List.of(task("task-1")));

        mockMvc.perform(get("/api/agent/tasks").param("userId", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].taskId").value("task-1"));
    }

    @Test
    void anAdminListsEveryonesTasksOrOneUsers() throws Exception {
        when(requestUserContext.isAdmin()).thenReturn(true);

        mockMvc.perform(get("/api/agent/tasks")).andExpect(status().isOk());
        mockMvc.perform(get("/api/agent/tasks").param("userId", "2")).andExpect(status().isOk());

        verify(agentTaskService).listTasks(null);
        verify(agentTaskService).listTasks(2L);
    }

    /**
     * 归属在 service 里查：controller 不读任务，查不了。错误照常包成 Result。
     */
    @Test
    void cancellingSurfacesTheServicesOwnershipRefusalAsAResult() throws Exception {
        when(agentTaskService.cancelTask("task-2"))
                .thenThrow(new SecurityException("No permission to access this Agent task"));

        mockMvc.perform(post("/api/agent/tasks/task-2/cancel"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
    }

    private AgentTaskResponse task(String taskId) {
        AgentTaskResponse response = new AgentTaskResponse();
        response.setTaskId(taskId);
        response.setStatus("success");
        return response;
    }
}
