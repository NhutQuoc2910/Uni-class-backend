package vn.edu.uit.edulens.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import vn.edu.uit.edulens.config.SecurityConfig;
import vn.edu.uit.edulens.exception.AppException;
import vn.edu.uit.edulens.exception.ErrorCode;
import vn.edu.uit.edulens.security.CustomUserDetailsService;
import vn.edu.uit.edulens.security.JwtAuthenticationFilter;
import vn.edu.uit.edulens.security.JwtTokenProvider;
import vn.edu.uit.edulens.service.AdminExportService;

import java.nio.charset.StandardCharsets;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AdminExportController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, AdminRequestExceptionHandler.class})
class AdminExportControllerTest {

    @Autowired private MockMvc mvc;
    @MockBean private AdminExportService exportService;
    @MockBean private CustomUserDetailsService users;
    @MockBean private JwtTokenProvider tokens;

    @Test
    void enforcesRbacAndSetsCsvHeaders() throws Exception {
        mvc.perform(get("/api/v1/admin/exports/users"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/admin/exports/users").with(user("student").roles("STUDENT")))
                .andExpect(status().isForbidden());

        byte[] sampleBytes = "\uFEFFHọ tên\r\nAn\r\n".getBytes(StandardCharsets.UTF_8);
        when(exportService.exportUsers(null, null, null))
                .thenReturn(new AdminExportService.ExportCsvPayload(sampleBytes, "uniclass-users-20261130-2100.csv", 1));

        mvc.perform(get("/api/v1/admin/exports/users").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "text/csv;charset=UTF-8"))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"uniclass-users-20261130-2100.csv\""))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Export-Row-Count", "1"))
                .andExpect(content().bytes(sampleBytes));
    }

    @Test
    void returnsJsonErrorWithoutCsvHeadersWhenRowCapExceededOrParamInvalid() throws Exception {
        when(exportService.exportClasses(null, null, null))
                .thenThrow(new AppException(ErrorCode.INVALID_INPUT, "Số lượng bản ghi vượt quá giới hạn 10.000 dòng khi xuất CSV."));

        mvc.perform(get("/api/v1/admin/exports/classes").with(user("admin").roles("ADMIN")))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().doesNotExist(HttpHeaders.CONTENT_DISPOSITION))
                .andExpect(jsonPath("$.code").value(ErrorCode.INVALID_INPUT.getCode()));

        mvc.perform(get("/api/v1/admin/exports/attendance-sessions").with(user("admin").roles("ADMIN"))
                        .param("classId", "bad-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ErrorCode.INVALID_INPUT.getCode()));
    }
}
