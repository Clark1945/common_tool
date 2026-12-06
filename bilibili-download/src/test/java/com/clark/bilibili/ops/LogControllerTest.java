package com.clark.bilibili.ops;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(LogController.class)
class LogControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private LogExportService logs;

    @Test
    void listsLogFilesAsJson() throws Exception {
        when(logs.list()).thenReturn(List.of(
                new LogExportService.LogFile("bilibili-download.log", 2048L, Instant.parse("2026-08-16T10:00:00Z"))));

        mockMvc.perform(get("/api/logs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].fileName").value("bilibili-download.log"))
                .andExpect(jsonPath("$[0].sizeBytes").value(2048));
    }

    @Test
    void exportReturnsNotFoundWhenNoLogFileExists() throws Exception {
        when(logs.hasAnyLogFile()).thenReturn(false);

        mockMvc.perform(get("/api/logs/export")).andExpect(status().isNotFound());
    }

    @Test
    void exportStreamsAZipWithAttachmentHeader() throws Exception {
        when(logs.hasAnyLogFile()).thenReturn(true);

        mockMvc.perform(get("/api/logs/export"))
                .andExpect(status().isOk())
                .andExpect(result -> {
                    String disposition = result.getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION);
                    org.assertj.core.api.Assertions.assertThat(disposition)
                            .contains("attachment").contains(".zip");
                });
    }
}
