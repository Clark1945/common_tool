package com.clark.bilibili.download;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(FileController.class)
class FileControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private DownloadedFileService files;

    @Test
    void listsFilesAsJson() throws Exception {
        when(files.list()).thenReturn(List.of(
                new DownloadedFileService.FileEntry("UP/video.mp4", "UP", "video.mp4", 12345L,
                        Instant.parse("2026-08-16T10:00:00Z"))));

        mockMvc.perform(get("/api/files"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].relativePath").value("UP/video.mp4"))
                .andExpect(jsonPath("$[0].uploaderName").value("UP"))
                .andExpect(jsonPath("$[0].sizeBytes").value(12345));
    }

    @Test
    void deleteReturnsNoContentOnSuccess() throws Exception {
        when(files.delete(eq("UP/video.mp4"))).thenReturn(true);

        mockMvc.perform(delete("/api/files").param("path", "UP/video.mp4"))
                .andExpect(status().isNoContent());
    }

    @Test
    void deleteReturnsNotFoundWhenFileIsAlreadyGone() throws Exception {
        when(files.delete(eq("UP/missing.mp4"))).thenReturn(false);

        mockMvc.perform(delete("/api/files").param("path", "UP/missing.mp4"))
                .andExpect(status().isNotFound());
    }

    @Test
    void deleteReturnsBadRequestForPathEscapingRoot() throws Exception {
        when(files.delete(eq("../../etc/passwd"))).thenThrow(new IllegalArgumentException("非法路徑"));

        mockMvc.perform(delete("/api/files").param("path", "../../etc/passwd"))
                .andExpect(status().isBadRequest());
    }
}
