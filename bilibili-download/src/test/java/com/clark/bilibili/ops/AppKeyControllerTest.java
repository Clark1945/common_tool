package com.clark.bilibili.ops;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.clark.bilibili.api.FallbackVideoSource;
import com.clark.bilibili.state.AppKeyStore;

@WebMvcTest(AppKeyController.class)
class AppKeyControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AppKeyStore store;

    @MockitoBean
    private FallbackVideoSource source;

    @Test
    void reportsCurrentAppKeyState() throws Exception {
        when(store.appkey()).thenReturn("thekey");
        when(store.appsec()).thenReturn("thesec");
        when(store.isCustom()).thenReturn(true);
        when(store.updatedAt()).thenReturn(Instant.parse("2026-08-16T10:00:00Z"));

        mockMvc.perform(get("/api/appkey"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.appkey").value("thekey"))
                .andExpect(jsonPath("$.appsec").value("thesec"))
                .andExpect(jsonPath("$.custom").value(true))
                .andExpect(jsonPath("$.updatedAt").value("2026-08-16T10:00:00Z"));
    }

    @Test
    void updateStoresNewKeyAndClearsCooldown() throws Exception {
        mockMvc.perform(put("/api/appkey")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"appkey\":\"newkey\",\"appsec\":\"newsec\"}"))
                .andExpect(status().isOk());

        verify(store).update("newkey", "newsec");
        verify(source).clearPrimaryCooldown();
    }

    @Test
    void updateRejectsBlankFieldsWithoutTouchingStore() throws Exception {
        mockMvc.perform(put("/api/appkey")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"appkey\":\"\",\"appsec\":\"newsec\"}"))
                .andExpect(status().isBadRequest());

        verify(store, never()).update(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        verify(source, never()).clearPrimaryCooldown();
    }

    @Test
    void resetRestoresDefaultsAndClearsCooldown() throws Exception {
        mockMvc.perform(post("/api/appkey/reset")).andExpect(status().isOk());

        verify(store).reset();
        verify(source).clearPrimaryCooldown();
    }
}
