package com.clark.bilibili.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

class Murmur3Test {

    /**
     * 唯一能從規格直接推導的向量：seed 0 配空輸入，每一步運算的輸入都是 0，
     * 因此 h1 / h2 必為 0。用它守住整條計算鏈沒有多餘的常數混進來。
     */
    @Test
    void emptyInputWithZeroSeedHashesToZero() {
        assertThat(Murmur3.x64Hash128(new byte[0], 0)).containsExactly(0L, 0L);
        assertThat(Murmur3.buvidFp("", 0)).isEqualTo("0".repeat(32));
    }

    @Test
    void alwaysProduces32HexCharacters() {
        // 長度 1..40 涵蓋 tail 的每個 case，以及跨越 16 bytes 區塊邊界的情形
        for (int length = 1; length <= 40; length++) {
            String input = "x".repeat(length);

            assertThat(Murmur3.buvidFp(input, 31))
                    .as("長度 %d", length)
                    .hasSize(32)
                    .matches("[0-9a-f]{32}");
        }
    }

    @Test
    void isDeterministic() {
        String payload = "{\"3064\":1,\"5062\":\"1786000000000\"}";

        assertThat(Murmur3.buvidFp(payload, 31)).isEqualTo(Murmur3.buvidFp(payload, 31));
    }

    @Test
    void seedChangesTheResult() {
        String payload = "{\"3064\":1}";

        assertThat(Murmur3.buvidFp(payload, 31)).isNotEqualTo(Murmur3.buvidFp(payload, 0));
    }

    /** 指紋只要動一個位元組，hash 就該完全不同 —— 否則相近的裝置會算出相近的 fp。 */
    @Test
    void singleByteChangeAvalanches() {
        assertThat(Murmur3.buvidFp("payload-a", 31)).isNotEqualTo(Murmur3.buvidFp("payload-b", 31));
    }

    /**
     * B站的輸出格式是兩個 64 位結果各自交換高低 32 位後串接。
     * 這個交換沒有演算法上的理由，是逆向而來的，因此單獨釘住它 ——
     * 寫錯的話 hash 本身仍然「看起來正常」，只是永遠對不上 B站算出的值。
     */
    @Test
    void formatsAsTwoHalvesWithSwapped32BitWords() {
        String payload = "fingerprint";
        long[] hash = Murmur3.x64Hash128(payload.getBytes(StandardCharsets.UTF_8), 31);

        String expected = "%016x%016x".formatted(
                ((hash[0] & 0xFFFFFFFFL) << 32) | ((hash[0] >>> 32) & 0xFFFFFFFFL),
                ((hash[1] & 0xFFFFFFFFL) << 32) | ((hash[1] >>> 32) & 0xFFFFFFFFL));

        assertThat(Murmur3.buvidFp(payload, 31)).isEqualTo(expected);
    }
}
