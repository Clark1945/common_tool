package com.clark.bilibili.download;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.Test;

class DownloadHistoryTest {

    private final DownloadHistory history = new DownloadHistory();

    private static DownloadTask task(String bvid) {
        return new DownloadTask(bvid, "《" + bvid + "》", "某 UP 主",
                Instant.parse("2026-08-16T00:00:00Z"), Instant.parse("2026-08-16T10:00:00Z"), 0);
    }

    @Test
    void keepsMostRecentFirst() {
        history.record(task("BV1"), DownloadResult.success("ok"), Instant.parse("2026-08-16T10:00:05Z"));
        history.record(task("BV2"), DownloadResult.success("ok"), Instant.parse("2026-08-16T10:00:09Z"));

        assertThat(history.recent()).extracting(DownloadHistory.Entry::bvid).containsExactly("BV2", "BV1");
    }

    /** 有上限是刻意的：長期運作下無界的觀測緩衝會變成另一個無聲吃記憶體的地方。 */
    @Test
    void discardsOldestBeyondTheCap() {
        for (int i = 0; i < 80; i++) {
            history.record(task("BV" + i), DownloadResult.success("ok"), Instant.parse("2026-08-16T10:00:05Z"));
        }

        assertThat(history.recent()).hasSize(50);
        assertThat(history.recent().get(0).bvid()).isEqualTo("BV79");
        assertThat(history.recent()).extracting(DownloadHistory.Entry::bvid).doesNotContain("BV0");
    }

    /** 累計次數不受環形緩衝的上限影響，否則長期運作後「總共成功幾次」就會失真。 */
    @Test
    void countsEveryOutcomeEvenAfterEntriesAreEvicted() {
        for (int i = 0; i < 60; i++) {
            history.record(task("BV" + i), DownloadResult.success("ok"), Instant.now());
        }
        history.record(task("BVx"), DownloadResult.retryable("網路中斷"), Instant.now());
        history.record(task("BVy"), DownloadResult.fatal("缺 ffmpeg"), Instant.now());

        DownloadHistory.Stats stats = history.stats();
        assertThat(stats.successCount()).isEqualTo(60);
        assertThat(stats.retryableCount()).isEqualTo(1);
        assertThat(stats.fatalCount()).isEqualTo(1);
    }

    /** 耗時要從最初的偵測起算，重試也一樣 —— 那才是「從發現到落地花了多久」。 */
    @Test
    void measuresElapsedTimeFromDetectionNotFromThisAttempt() {
        DownloadTask retried = task("BV1").nextAttempt().nextAttempt();

        history.record(retried, DownloadResult.success("ok"), Instant.parse("2026-08-16T10:02:30Z"));

        DownloadHistory.Entry entry = history.recent().get(0);
        assertThat(entry.elapsedSinceDetectionMillis()).isEqualTo(150_000);
        assertThat(entry.attempt()).isEqualTo(2);
    }

    /** 轉由 API 備援也算「有東西在失敗、但機制會自己處理」，與重試同一級，不算需要人處理。 */
    @Test
    void countsAFallbackAsRetryableNotFatal() {
        history.record(task("BV1"), DownloadResult.fallback("yt-dlp 失敗"), Instant.now());

        DownloadHistory.Stats stats = history.stats();
        assertThat(stats.retryableCount()).isEqualTo(1);
        assertThat(stats.fatalCount()).isZero();
        assertThat(history.recent().get(0).outcome()).isEqualTo(DownloadResult.Outcome.FALLBACK);
    }

    @Test
    void startsEmpty() {
        assertThat(history.recent()).isEmpty();
        assertThat(history.stats()).isEqualTo(new DownloadHistory.Stats(0, 0, 0));
    }
}
