package com.clark.bilibili.api;

import java.nio.charset.StandardCharsets;

/**
 * MurmurHash3 x64 128-bit，B站前端用它從瀏覽器指紋算出 {@code buvid_fp} cookie。
 * <p>
 * 演算法本身是公開且明確的規格，但**輸出格式是逆向而來的**：B站把兩個 64 位結果各自
 * 交換高低 32 位後，再補零串成 32 個十六進位字元。這個 32 位交換沒有任何演算法上的理由，
 * 純粹是前端 JS 以兩個 32 位數表示 64 位數所留下的痕跡 —— 也正因為它沒道理，猜不出來，
 * 只能照著抄。
 *
 * @see #buvidFp(String, int)
 */
public final class Murmur3 {

    private static final long C1 = 0x87c37b91114253d5L;
    private static final long C2 = 0x4cf5ad432745937fL;

    private Murmur3() {
    }

    /**
     * 算出 B站格式的 {@code buvid_fp}：32 個十六進位字元。
     *
     * @param payload 指紋 payload 的 JSON 字串，必須與送給 ExClimbWuzhi 的完全相同
     * @param seed    B站前端使用的 seed
     */
    public static String buvidFp(String payload, int seed) {
        long[] hash = x64Hash128(payload.getBytes(StandardCharsets.UTF_8), seed);
        return "%016x%016x".formatted(swap32(hash[0]), swap32(hash[1]));
    }

    /** 交換 64 位數的高低 32 位。 */
    private static long swap32(long value) {
        return ((value & 0xFFFFFFFFL) << 32) | ((value >>> 32) & 0xFFFFFFFFL);
    }

    /** 標準 MurmurHash3 x64 128-bit，回傳 {@code [h1, h2]}。 */
    static long[] x64Hash128(byte[] data, int seed) {
        int length = data.length;
        int blocks = length / 16;

        // seed 在原始規格中是 32 位無號數
        long h1 = seed & 0xFFFFFFFFL;
        long h2 = seed & 0xFFFFFFFFL;

        for (int i = 0; i < blocks; i++) {
            int offset = i * 16;
            long k1 = littleEndianLong(data, offset);
            long k2 = littleEndianLong(data, offset + 8);

            k1 *= C1;
            k1 = Long.rotateLeft(k1, 31);
            k1 *= C2;
            h1 ^= k1;

            h1 = Long.rotateLeft(h1, 27);
            h1 += h2;
            h1 = h1 * 5 + 0x52dce729L;

            k2 *= C2;
            k2 = Long.rotateLeft(k2, 33);
            k2 *= C1;
            h2 ^= k2;

            h2 = Long.rotateLeft(h2, 31);
            h2 += h1;
            h2 = h2 * 5 + 0x38495ab5L;
        }

        // 尾端不滿 16 bytes 的部分，逐一位移堆進 k1 / k2
        long k1 = 0;
        long k2 = 0;
        int tail = blocks * 16;
        int remaining = length & 15;

        if (remaining >= 15) {
            k2 ^= (long) (data[tail + 14] & 0xFF) << 48;
        }
        if (remaining >= 14) {
            k2 ^= (long) (data[tail + 13] & 0xFF) << 40;
        }
        if (remaining >= 13) {
            k2 ^= (long) (data[tail + 12] & 0xFF) << 32;
        }
        if (remaining >= 12) {
            k2 ^= (long) (data[tail + 11] & 0xFF) << 24;
        }
        if (remaining >= 11) {
            k2 ^= (long) (data[tail + 10] & 0xFF) << 16;
        }
        if (remaining >= 10) {
            k2 ^= (long) (data[tail + 9] & 0xFF) << 8;
        }
        if (remaining >= 9) {
            k2 ^= data[tail + 8] & 0xFF;
            k2 *= C2;
            k2 = Long.rotateLeft(k2, 33);
            k2 *= C1;
            h2 ^= k2;
        }

        if (remaining >= 8) {
            k1 ^= (long) (data[tail + 7] & 0xFF) << 56;
        }
        if (remaining >= 7) {
            k1 ^= (long) (data[tail + 6] & 0xFF) << 48;
        }
        if (remaining >= 6) {
            k1 ^= (long) (data[tail + 5] & 0xFF) << 40;
        }
        if (remaining >= 5) {
            k1 ^= (long) (data[tail + 4] & 0xFF) << 32;
        }
        if (remaining >= 4) {
            k1 ^= (long) (data[tail + 3] & 0xFF) << 24;
        }
        if (remaining >= 3) {
            k1 ^= (long) (data[tail + 2] & 0xFF) << 16;
        }
        if (remaining >= 2) {
            k1 ^= (long) (data[tail + 1] & 0xFF) << 8;
        }
        if (remaining >= 1) {
            k1 ^= data[tail] & 0xFF;
            k1 *= C1;
            k1 = Long.rotateLeft(k1, 31);
            k1 *= C2;
            h1 ^= k1;
        }

        h1 ^= length;
        h2 ^= length;

        h1 += h2;
        h2 += h1;

        h1 = fmix64(h1);
        h2 = fmix64(h2);

        h1 += h2;
        h2 += h1;

        return new long[] { h1, h2 };
    }

    private static long littleEndianLong(byte[] data, int offset) {
        long value = 0;
        for (int i = 7; i >= 0; i--) {
            value = (value << 8) | (data[offset + i] & 0xFF);
        }
        return value;
    }

    private static long fmix64(long k) {
        k ^= k >>> 33;
        k *= 0xff51afd7ed558ccdL;
        k ^= k >>> 33;
        k *= 0xc4ceb9fe1a85ec53L;
        k ^= k >>> 33;
        return k;
    }
}
