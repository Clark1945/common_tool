package com.clark.bilibili.download;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

class DownloadQueueTest {

    private final DownloadQueue queue = new DownloadQueue();

    private static DownloadTask task(String bvid) {
        return DownloadTask.of(bvid, "標題", "UP 主", Instant.ofEpochSecond(1700000000L));
    }

    @Test
    void deliversSubmittedTask() throws Exception {
        assertThat(queue.submit(task("BV1"))).isTrue();

        DownloadTask taken = queue.poll(1, TimeUnit.SECONDS);

        assertThat(taken).isNotNull();
        assertThat(taken.bvid()).isEqualTo("BV1");
        assertThat(queue.size()).isZero();
    }

    @Test
    void preservesFifoOrder() throws Exception {
        queue.submit(task("BV1"));
        queue.submit(task("BV2"));

        assertThat(queue.poll(1, TimeUnit.SECONDS).bvid()).isEqualTo("BV1");
        assertThat(queue.poll(1, TimeUnit.SECONDS).bvid()).isEqualTo("BV2");
    }

    @Test
    void returnsNullWhenEmpty() throws Exception {
        assertThat(queue.poll(10, TimeUnit.MILLISECONDS)).isNull();
    }

    /**
     * 佇列滿時必須拒絕而非阻塞：呼叫端是輪詢執行緒，
     * 在那裡阻塞會讓監控整個停擺，那比漏一次下載嚴重得多。
     */
    @Test
    void rejectsInsteadOfBlockingWhenFull() {
        for (int i = 0; i < 1000; i++) {
            assertThat(queue.submit(task("BV" + i))).as("第 %d 筆", i).isTrue();
        }

        assertThat(queue.submit(task("overflow"))).isFalse();
        assertThat(queue.size()).isEqualTo(1000);
    }

    @Test
    void retryKeepsIdentityButAdvancesAttempt() {
        DownloadTask original = task("BV1");
        DownloadTask retried = original.nextAttempt();

        assertThat(retried.attempt()).isEqualTo(1);
        assertThat(retried.bvid()).isEqualTo(original.bvid());
        // 偵測時間保持不變，才看得出這筆從發現到成功總共拖了多久
        assertThat(retried.detectedAt()).isEqualTo(original.detectedAt());
    }

    @Test
    void buildsVideoUrlFromBvid() {
        assertThat(task("BV1xJgM6ZEoa").videoUrl()).isEqualTo("https://www.bilibili.com/video/BV1xJgM6ZEoa");
    }
}
