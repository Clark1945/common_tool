package com.clark.bilibili.download;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.clark.bilibili.download.ManualDownloadService.InvalidInputException;
import com.clark.bilibili.download.ManualDownloadService.QueueFullException;

@WebMvcTest(ManualDownloadController.class)
class ManualDownloadControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ManualDownloadService service;

    private org.springframework.test.web.servlet.ResultActions postJson(String json) throws Exception {
        return mockMvc.perform(post("/api/downloads").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Test
    void acceptsAndEchoesWhatWasQueued() throws Exception {
        when(service.submit("BV1KGHg6hEz8", MediaFormat.MP3)).thenReturn(
                new ManualDownloadService.Accepted("BV1KGHg6hEz8", "花开🌸绫波MMD", "梅尔特LIth", MediaFormat.MP3));

        postJson("{\"input\":\"BV1KGHg6hEz8\",\"format\":\"MP3\"}")
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.bvid").value("BV1KGHg6hEz8"))
                .andExpect(jsonPath("$.title").value("花开🌸绫波MMD"))
                .andExpect(jsonPath("$.format").value("MP3"));
    }

    @Test
    void formatIsCaseInsensitive() throws Exception {
        when(service.submit(any(), eq(MediaFormat.MP4))).thenReturn(
                new ManualDownloadService.Accepted("BV1KGHg6hEz8", "t", "u", MediaFormat.MP4));

        postJson("{\"input\":\"BV1KGHg6hEz8\",\"format\":\"mp4\"}").andExpect(status().isAccepted());
    }

    @Test
    void rejectsAnUnknownFormatWithoutCallingTheService() throws Exception {
        postJson("{\"input\":\"BV1KGHg6hEz8\",\"format\":\"flv\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("格式")));

        verify(service, never()).submit(any(), any());
    }

    @Test
    void rejectsAMissingBody() throws Exception {
        mockMvc.perform(post("/api/downloads").contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest());
    }

    @Test
    void reportsInvalidInputAsBadRequestWithAUserFacingMessage() throws Exception {
        when(service.submit(any(), any())).thenThrow(new InvalidInputException("看不出這是哪一部影片"));

        postJson("{\"input\":\"hello\",\"format\":\"MP4\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("看不出這是哪一部影片"));
    }

    @Test
    void reportsALookupFailureAsBadGateway() throws Exception {
        when(service.submit(any(), any())).thenThrow(new IOException("業務碼 -404：啥都木有"));

        postJson("{\"input\":\"BV1KGHg6hEz8\",\"format\":\"MP4\"}")
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("-404")));
    }

    @Test
    void reportsAFullQueueAsServiceUnavailable() throws Exception {
        when(service.submit(any(), any())).thenThrow(new QueueFullException("下載佇列已滿"));

        postJson("{\"input\":\"BV1KGHg6hEz8\",\"format\":\"MP4\"}").andExpect(status().isServiceUnavailable());
    }
}
