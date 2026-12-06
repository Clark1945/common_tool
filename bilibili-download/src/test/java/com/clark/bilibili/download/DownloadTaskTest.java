package com.clark.bilibili.download;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class DownloadTaskTest {

    private static final Instant PUBLISHED = Instant.parse("2026-10-25T03:43:24Z");

    @Test
    void automaticTasksAreMp4AndNotManual() {
        DownloadTask task = DownloadTask.of("BV1", "標題", "UP", PUBLISHED);

        assertThat(task.format()).isEqualTo(MediaFormat.MP4);
        assertThat(task.manual()).isFalse();
        assertThat(task.attempt()).isZero();
    }

    @Test
    void manualTasksCarryTheirFormat() {
        DownloadTask task = DownloadTask.manual("BV1", "標題", "UP", PUBLISHED, MediaFormat.MP3);

        assertThat(task.format()).isEqualTo(MediaFormat.MP3);
        assertThat(task.manual()).isTrue();
    }

    @Test
    void theSixArgumentConstructorStaysAnAutomaticMp4Task() {
        DownloadTask task = new DownloadTask("BV1", "標題", "UP", PUBLISHED, PUBLISHED, 2);

        assertThat(task.format()).isEqualTo(MediaFormat.MP4);
        assertThat(task.manual()).isFalse();
    }

    @Test
    void aMissingFormatDefaultsToMp4() {
        assertThat(new DownloadTask("BV1", "t", "u", PUBLISHED, PUBLISHED, 0, null, false).format())
                .isEqualTo(MediaFormat.MP4);
    }

    /** 重試時若丟掉格式或「手動」旗標，一部要 MP3 的影片會悄悄變成 MP4 下載。 */
    @Test
    void retryingKeepsTheFormatTheManualFlagAndTheOriginalDetectionTime() {
        DownloadTask first = DownloadTask.manual("BV1", "標題", "UP", PUBLISHED, MediaFormat.MP3);

        DownloadTask retried = first.nextAttempt().nextAttempt();

        assertThat(retried.attempt()).isEqualTo(2);
        assertThat(retried.format()).isEqualTo(MediaFormat.MP3);
        assertThat(retried.manual()).isTrue();
        assertThat(retried.detectedAt()).isEqualTo(first.detectedAt());
    }

    @ParameterizedTest
    @ValueSource(strings = {"MP4", "mp4", " Mp4 "})
    void parsesMp4InAnyCase(String value) {
        assertThat(MediaFormat.parse(value)).isEqualTo(MediaFormat.MP4);
    }

    @ParameterizedTest
    @ValueSource(strings = {"MP3", "mp3"})
    void parsesMp3InAnyCase(String value) {
        assertThat(MediaFormat.parse(value)).isEqualTo(MediaFormat.MP3);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"flv", "wav", "mp5"})
    void returnsNullForUnknownFormats(String value) {
        assertThat(MediaFormat.parse(value)).isNull();
    }

    @Test
    void extensionsAreWithoutADot() {
        assertThat(MediaFormat.MP4.extension()).isEqualTo("mp4");
        assertThat(MediaFormat.MP3.extension()).isEqualTo("mp3");
    }
}
