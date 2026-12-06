package com.clark.bilibili.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

class WbiSignerTest {

    // bilibili-API-collect 文件中的範例 key 與預期輸出
    private static final String IMG_KEY = "7cd084941338484aae1ad9425b84077c";
    private static final String SUB_KEY = "4932caff0ff746eab6f01bf08b70ac45";

    @Test
    void derivesMixinKeyFromOfficialSample() {
        assertThat(WbiSigner.mixinKey(IMG_KEY, SUB_KEY))
                .isEqualTo("ea1db124af3c7062474693fa704f4ff8");
    }

    @Test
    void signsOfficialSampleParams() {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("foo", "114");
        params.put("bar", "514");
        params.put("zab", "1919810");

        String query = WbiSigner.sign(params, WbiSigner.mixinKey(IMG_KEY, SUB_KEY), 1702204169L);

        assertThat(query).isEqualTo(
                "bar=514&foo=114&wts=1702204169&zab=1919810&w_rid=8f6f2b5b3d485fe1886cec6a0be8c5d4");
    }

    @Test
    void sortsParamsAndAppendsWts() {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("zzz", "1");
        params.put("aaa", "2");

        String query = WbiSigner.sign(params, "key", 1700000000L);

        assertThat(query).startsWith("aaa=2&wts=1700000000&zzz=1&w_rid=");
    }

    @Test
    void stripsForbiddenCharactersFromValues() {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("keyword", "a!b'c(d)e*f");

        String query = WbiSigner.sign(params, "key", 1700000000L);

        assertThat(query).startsWith("keyword=abcdef&");
    }

    @Test
    void encodesSpaceAsPercent20() {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("keyword", "hello world");

        String query = WbiSigner.sign(params, "key", 1700000000L);

        assertThat(query).startsWith("keyword=hello%20world&");
    }
}