package com.clark.bilibili.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.clark.bilibili.alert.AlertService;
import com.clark.bilibili.api.dto.SpaceVideoResponse.VideoItem;
import com.clark.bilibili.guard.ApiHealth;
import com.clark.bilibili.guard.ValidationResult;

class FallbackVideoSourceTest {

    private AppApiClient app;
    private BilibiliApiClient web;
    private FallbackVideoSource source;

    private static final VideoItem VIDEO = new VideoItem("BV1", 1L, "測試影片", 1786737210L, "02:11", "作者");

    @BeforeEach
    void setUp() {
        app = mock(AppApiClient.class);
        web = mock(BilibiliApiClient.class);
        when(app.sourceName()).thenReturn("app 端");
        when(web.sourceName()).thenReturn("web 端");
        source = new FallbackVideoSource(app, web, mock(AlertService.class));
    }

    private static SpaceVideoFetch ok() {
        return new SpaceVideoFetch(ValidationResult.ok(), List.of(VIDEO));
    }

    @Test
    void usesPrimaryWhenItSucceeds() {
        when(app.fetchLatestVideos("1")).thenReturn(ok());

        assertThat(source.fetchLatestVideos("1").videos()).containsExactly(VIDEO);
        // 主來源成功時不該白打備援一次
        verify(web, never()).fetchLatestVideos("1");
    }

    @Test
    void fallsBackToWebWhenPrimaryIsRateLimited() {
        when(app.fetchLatestVideos("1")).thenReturn(SpaceVideoFetch.failed(ValidationResult.rateLimited("HTTP 412")));
        when(web.fetchLatestVideos("1")).thenReturn(ok());

        SpaceVideoFetch fetch = source.fetchLatestVideos("1");

        assertThat(fetch.validation().isOk()).isTrue();
        assertThat(fetch.videos()).containsExactly(VIDEO);
    }

    /**
     * 限流是暫時的，下一輪仍該先試主來源 —— 冷卻只適用於憑證失效。
     */
    @Test
    void keepsRetryingPrimaryAfterRateLimit() {
        when(app.fetchLatestVideos("1")).thenReturn(SpaceVideoFetch.failed(ValidationResult.rateLimited("HTTP 412")));
        when(web.fetchLatestVideos("1")).thenReturn(ok());

        source.fetchLatestVideos("1");
        source.fetchLatestVideos("1");

        verify(app, times(2)).fetchLatestVideos("1");
    }

    /**
     * appkey 被停用時每輪都重試主來源，只是每輪白打一個必定失敗的請求，
     * 而反覆送出無效簽名本身就是不必要的曝光。
     */
    @Test
    void stopsCallingPrimaryAfterCredentialFailure() {
        when(app.fetchLatestVideos("1"))
                .thenReturn(SpaceVideoFetch.failed(ValidationResult.needsAttention("業務碼 -3：签名错误")));
        when(web.fetchLatestVideos("1")).thenReturn(ok());

        source.fetchLatestVideos("1");
        source.fetchLatestVideos("1");
        source.fetchLatestVideos("1");

        // 第一次觸發冷卻，之後直接走備援
        verify(app, times(1)).fetchLatestVideos("1");
        verify(web, times(3)).fetchLatestVideos("1");
    }

    @Test
    void reportsBothReasonsWhenEverythingFails() {
        when(app.fetchLatestVideos("1")).thenReturn(SpaceVideoFetch.failed(ValidationResult.rateLimited("app 擋了")));
        when(web.fetchLatestVideos("1")).thenReturn(SpaceVideoFetch.failed(ValidationResult.rateLimited("web 擋了")));

        ValidationResult validation = source.fetchLatestVideos("1").validation();

        assertThat(validation.health()).isEqualTo(ApiHealth.RATE_LIMITED);
        assertThat(validation.reason()).contains("app 擋了").contains("web 擋了");
    }

    /**
     * 憑證失效若被另一邊的限流蓋掉，那個該被看見的訊號就沉了。
     */
    @Test
    void escalatesToNeedsAttentionIfEitherSideDoes() {
        when(app.fetchLatestVideos("1"))
                .thenReturn(SpaceVideoFetch.failed(ValidationResult.needsAttention("業務碼 -3：签名错误")));
        when(web.fetchLatestVideos("1")).thenReturn(SpaceVideoFetch.failed(ValidationResult.rateLimited("HTTP 412")));

        ValidationResult validation = source.fetchLatestVideos("1").validation();

        assertThat(validation.health()).isEqualTo(ApiHealth.NEEDS_ATTENTION);
    }
}
