package com.clark.bilibili.download;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.clark.bilibili.download.PlayInfo.Stream;
import com.clark.bilibili.download.PlayInfo.Streams;

class PlayInfoTest {

    private static Stream video(int id, String codecs, long bandwidth) {
        return new Stream(id, codecs, 1920, 1080, bandwidth, List.of("http://cdn/" + id + codecs));
    }

    private static Stream audio(int id, long bandwidth) {
        return new Stream(id, "mp4a.40.2", 0, 0, bandwidth, List.of("http://cdn/a" + id));
    }

    private static Streams streams(List<Stream> video) {
        return new Streams(video, List.of(audio(30216, 100_000)));
    }

    @Test
    void picksTheHighestQuality() {
        Streams streams = streams(List.of(
                video(32, "avc1.64001F", 800_000),
                video(80, "avc1.640032", 4_000_000),
                video(64, "avc1.64001F", 1_500_000)));

        assertThat(streams.bestVideo().id()).isEqualTo(80);
    }

    /** 合併成 mp4 後要能在各種裝置直接播放，同畫質下 H.264 的相容性最好。 */
    @Test
    void prefersH264OverOtherCodecsAtTheSameQuality() {
        Streams streams = streams(List.of(
                video(80, "av01.0.08M.08", 9_000_000),
                video(80, "hev1.1.6.L120", 6_000_000),
                video(80, "avc1.640032", 4_000_000)));

        assertThat(streams.bestVideo().codecs()).startsWith("avc1");
    }

    @Test
    void prefersHevcOverAv1WhenThereIsNoH264() {
        Streams streams = streams(List.of(
                video(80, "av01.0.08M.08", 9_000_000),
                video(80, "hvc1.1.6.L120", 6_000_000)));

        assertThat(streams.bestVideo().codecs()).startsWith("hvc1");
    }

    @Test
    void higherQualityBeatsBetterCodec() {
        Streams streams = streams(List.of(
                video(64, "avc1.64001F", 1_500_000),
                video(80, "av01.0.08M.08", 3_000_000)));

        assertThat(streams.bestVideo().id()).isEqualTo(80);
    }

    @Test
    void breaksTiesWithHigherBandwidth() {
        Streams streams = streams(List.of(
                video(80, "avc1.640032", 3_000_000),
                video(80, "avc1.640032", 4_500_000)));

        assertThat(streams.bestVideo().bandwidth()).isEqualTo(4_500_000);
    }

    /** HDR 與杜比視界需要播放器特別支援，選到了常常是一片色偏。 */
    @Test
    void avoidsHdrAndDolbyVisionWhenOrdinaryQualityExists() {
        Streams streams = streams(List.of(
                video(126, "dvh1.08.07", 9_000_000),
                video(125, "hev1.2.4.L153", 8_000_000),
                video(120, "avc1.640034", 7_000_000)));

        assertThat(streams.bestVideo().id()).isEqualTo(120);
    }

    @Test
    void usesHdrIfItIsTheOnlyChoice() {
        Streams streams = streams(List.of(video(125, "hev1.2.4.L153", 8_000_000)));

        assertThat(streams.bestVideo().id()).isEqualTo(125);
    }

    @Test
    void picksTheHighestBitrateAudio() {
        Streams streams = new Streams(List.of(video(80, "avc1.640032", 1)),
                List.of(audio(30216, 66_000), audio(30280, 205_000), audio(30232, 132_000)));

        assertThat(streams.bestAudio().id()).isEqualTo(30280);
    }

    @Test
    void failsClearlyWhenThereAreNoStreams() {
        Streams empty = new Streams(List.of(), List.of());

        assertThatThrownBy(empty::bestVideo).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(empty::bestAudio).isInstanceOf(IllegalStateException.class);
    }
}
