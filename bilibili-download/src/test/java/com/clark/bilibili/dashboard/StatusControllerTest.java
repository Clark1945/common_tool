package com.clark.bilibili.dashboard;

import static org.mockito.Mockito.when;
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

import com.clark.bilibili.guard.ApiHealth;

/**
 * 守住頁面依賴的 JSON 契約：時間是 ISO-8601 字串、時間長度是毫秒數字。
 * <p>
 * 這兩件事若被 Jackson 設定變動悄悄改掉（例如時間變成 epoch 秒的浮點數），
 * 後端測試會全綠而頁面上的倒數會壞掉 —— 正是那種不會有人發現的失敗。
 */
@WebMvcTest(StatusController.class)
class StatusControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private StatusService statusService;

    private static SystemStatus sample() {
        return new SystemStatus(
                Instant.parse("2026-08-16T10:00:00Z"),
                SystemStatus.Overall.DEGRADED,
                new SystemStatus.Jvm(Instant.parse("2026-08-16T08:00:00Z"), 7_200_000, 128_000_000, 512_000_000),
                new SystemStatus.Source("app 端", "web 端", null, "app 端"),
                List.of(new SystemStatus.Uploader("123", "測試頻道", "https://space.bilibili.com/123",
                        Instant.parse("2026-08-16T09:59:15Z"), ApiHealth.RATE_LIMITED, "HTTP 412", 0,
                        Instant.parse("2026-08-16T10:04:00Z"), 2, 240_000L, 100, 3, 5, 42)),
                new SystemStatus.Downloads(0, 1000, null, List.of(), 5, 1, 0, List.of()),
                List.of(),
                new SystemStatus.Config(45_000, 15_000, 60_000, 1_800_000, 5, 1_800_000,
                        "./downloads", List.of("log")));
    }

    @Test
    void servesTheStatusSnapshotAsJson() throws Exception {
        when(statusService.current()).thenReturn(sample());

        mockMvc.perform(get("/api/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.overall").value("DEGRADED"))
                .andExpect(jsonPath("$.uploaders[0].name").value("測試頻道"))
                .andExpect(jsonPath("$.uploaders[0].lastHealth").value("RATE_LIMITED"))
                .andExpect(jsonPath("$.downloads.capacity").value(1000));
    }

    /** 頁面用 new Date(iso) 解析，所以必須是字串而非數字時間戳。 */
    @Test
    void writesInstantsAsIso8601Strings() throws Exception {
        when(statusService.current()).thenReturn(sample());

        mockMvc.perform(get("/api/status"))
                .andExpect(jsonPath("$.generatedAt").value("2026-08-16T10:00:00Z"))
                .andExpect(jsonPath("$.uploaders[0].nextPollAt").value("2026-08-16T10:04:00Z"));
    }

    /** 頁面直接拿毫秒算倒數與長度，不解析 PT4M 這種格式。 */
    @Test
    void writesDurationsAsMilliseconds() throws Exception {
        when(statusService.current()).thenReturn(sample());

        mockMvc.perform(get("/api/status"))
                .andExpect(jsonPath("$.uploaders[0].currentBackoffMillis").value(240000))
                .andExpect(jsonPath("$.config.pollBaseIntervalMillis").value(45000))
                .andExpect(jsonPath("$.jvm.uptimeMillis").value(7200000));
    }

    /** null 代表「不在退避中」，與 0（退避 0 秒）是不同的意思，不能被序列化抹平。 */
    @Test
    void keepsAbsentBackoffAsNull() throws Exception {
        SystemStatus noBackoff = new SystemStatus(
                sample().generatedAt(), SystemStatus.Overall.HEALTHY, sample().jvm(), sample().source(),
                List.of(new SystemStatus.Uploader("123", "測試頻道", "https://space.bilibili.com/123",
                        Instant.parse("2026-08-16T09:59:15Z"), ApiHealth.OK, "正常", 0,
                        Instant.parse("2026-08-16T10:00:45Z"), 0, null, 100, 0, 5, 42)),
                sample().downloads(), List.of(), sample().config());
        when(statusService.current()).thenReturn(noBackoff);

        mockMvc.perform(get("/api/status"))
                .andExpect(jsonPath("$.uploaders[0].currentBackoffMillis").doesNotExist());
    }
}
