package com.clark.bilibili.ops;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.clark.bilibili.poller.PollingScheduler;

@WebMvcTest(UploaderController.class)
class UploaderControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PollingScheduler scheduler;

    @Test
    void addReturnsCreatedWhenNewlyTracked() throws Exception {
        when(scheduler.addUploader(eq("123"), eq("測試頻道"))).thenReturn(true);

        mockMvc.perform(post("/api/uploaders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mid\":\"123\",\"name\":\"測試頻道\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    void addFallsBackToMidAsNameWhenNameIsBlank() throws Exception {
        when(scheduler.addUploader(eq("123"), eq("123"))).thenReturn(true);

        mockMvc.perform(post("/api/uploaders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mid\":\"123\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    void addReturnsConflictWhenAlreadyTracked() throws Exception {
        when(scheduler.addUploader(eq("123"), eq("123"))).thenReturn(false);

        mockMvc.perform(post("/api/uploaders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mid\":\"123\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void addRejectsNonNumericMid() throws Exception {
        mockMvc.perform(post("/api/uploaders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mid\":\"not-a-number\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void addRejectsBlankMid() throws Exception {
        mockMvc.perform(post("/api/uploaders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mid\":\"\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void removeReturnsNoContentWhenTracked() throws Exception {
        when(scheduler.removeUploader("123")).thenReturn(true);

        mockMvc.perform(delete("/api/uploaders/123")).andExpect(status().isNoContent());
    }

    @Test
    void removeReturnsNotFoundWhenNotTracked() throws Exception {
        when(scheduler.removeUploader("999")).thenReturn(false);

        mockMvc.perform(delete("/api/uploaders/999")).andExpect(status().isNotFound());
    }
}
