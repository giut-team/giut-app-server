package com.giut.server.profile.controller;

import com.giut.server.global.alert.DiscordAlertService;
import com.giut.server.global.exception.GlobalExceptionHandler;
import com.giut.server.profile.dto.response.DepartmentListResponse;
import com.giut.server.profile.service.DepartmentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static com.giut.server.profile.entity.UserProfile.CollegeType.ENGINEERING;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DepartmentControllerTest {

    private DepartmentService service;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        service = mock(DepartmentService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new DepartmentController(service))
                .setControllerAdvice(new GlobalExceptionHandler(mock(DiscordAlertService.class)))
                .build();
    }

    @Test
    void passesCollegeFilterOrNullToService() throws Exception {
        when(service.getDepartments(ENGINEERING)).thenReturn(new DepartmentListResponse(List.of()));
        when(service.getDepartments(null)).thenReturn(new DepartmentListResponse(List.of()));

        mockMvc.perform(get("/api/departments").param("college", "ENGINEERING")).andExpect(status().isOk());
        mockMvc.perform(get("/api/departments")).andExpect(status().isOk());

        verify(service).getDepartments(ENGINEERING);
        verify(service).getDepartments(null);
    }

    @Test
    void rejectsUnknownCollege() throws Exception {
        mockMvc.perform(get("/api/departments").param("college", "UNKNOWN")).andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }
}
