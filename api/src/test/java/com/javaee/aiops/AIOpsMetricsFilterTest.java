package com.javaee.aiops;

import com.javaee.common.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AIOpsMetricsFilterTest {

    private final MonitoringService monitoring = mock(MonitoringService.class);
    private MockMvc mockMvc;

    @RestController
    static class Endpoints {

        @GetMapping("/api/agent/ok")
        String ok() {
            return "ok";
        }

        @GetMapping("/api/agent/denied")
        String denied() {
            throw new SecurityException("No permission to access this Agent task");
        }

        @GetMapping("/api/documents/ok")
        String document() {
            return "ok";
        }
    }

    @BeforeEach
    void setUp() {
        AIOpsMetricsFilter filter = new AIOpsMetricsFilter();
        ReflectionTestUtils.setField(filter, "monitoringService", monitoring);
        mockMvc = MockMvcBuilders.standaloneSetup(new Endpoints())
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(filter)
                .build();
    }

    @Test
    void aSuccessfulRequestIsCountedAndTimed() throws Exception {
        mockMvc.perform(get("/api/agent/ok")).andExpect(status().isOk());

        verify(monitoring).incrementCounter("ai.requests");
        verify(monitoring).recordTimer(eq("ai.request"), anyLong());
        verify(monitoring, never()).incrementCounter("ai.errors");
    }

    /** 业务错误是 HTTP 200 加 Result.code：只看状态码就数不到它。 */
    @Test
    void anErrorAnsweredWithAResultStillCountsAsAnError() throws Exception {
        mockMvc.perform(get("/api/agent/denied"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));

        verify(monitoring).incrementCounter("ai.requests");
        verify(monitoring).incrementCounter("ai.errors");
    }

    @Test
    void requestsOutsideTheAgentAreNotCounted() throws Exception {
        mockMvc.perform(get("/api/documents/ok")).andExpect(status().isOk());

        verifyNoInteractions(monitoring);
    }
}
