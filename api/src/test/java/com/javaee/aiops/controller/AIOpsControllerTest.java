package com.javaee.aiops.controller;

import com.javaee.aiops.FaultDetector;
import com.javaee.aiops.MonitoringService;
import com.javaee.common.security.RequestUserContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AIOpsControllerTest {

    private MockMvc mockMvc;
    private MonitoringService monitoringService;
    private FaultDetector faultDetector;
    private RequestUserContext requestUserContext;

    @BeforeEach
    void setUp() {
        AIOpsController controller = new AIOpsController();
        monitoringService = mock(MonitoringService.class);
        faultDetector = mock(FaultDetector.class);
        requestUserContext = mock(RequestUserContext.class);

        when(requestUserContext.isAdmin()).thenReturn(false);

        ReflectionTestUtils.setField(controller, "monitoringService", monitoringService);
        ReflectionTestUtils.setField(controller, "faultDetector", faultDetector);
        ReflectionTestUtils.setField(controller, "requestUserContext", requestUserContext);

        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @Test
    void getMetricsAllowsNonAdmin() throws Exception {
        when(monitoringService.getAllMetrics()).thenReturn(Map.of("requests", 12L));

        mockMvc.perform(get("/api/aiops/monitor"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requests").value(12));
    }

    @Test
    void resetMetricsStillRequiresAdmin() {
        assertThatThrownBy(() -> mockMvc.perform(post("/api/aiops/metrics/reset")))
                .hasRootCauseInstanceOf(SecurityException.class)
                .hasMessageContaining("仅管理员可访问");
    }
}
