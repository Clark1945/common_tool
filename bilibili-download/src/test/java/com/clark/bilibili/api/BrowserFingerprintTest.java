package com.clark.bilibili.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class BrowserFingerprintTest {

    @Test
    void dmImgStrIsUnpaddedBase64OfWebglVersion() {
        assertThat(BrowserFingerprint.dmImgStr())
                .isEqualTo("V2ViR0wgMS4wIChPcGVuR0wgRVMgMi4wIENocm9taXVtKQ")
                .doesNotContain("=");
    }

    @Test
    void dmCoverImgStrEncodesRendererThenVendor() {
        assertThat(BrowserFingerprint.dmCoverImgStr()).doesNotContain("=");

        String decoded = new String(java.util.Base64.getDecoder()
                .decode(pad(BrowserFingerprint.dmCoverImgStr())), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(decoded).isEqualTo(BrowserFingerprint.RENDERER + BrowserFingerprint.VENDOR);
    }

    /**
     * 指紋 payload 與 dm_* 參數必須描述同一張顯示卡，
     * 兩邊對不上等於自報身分造假，是風控會抓的特徵。
     */
    @Test
    void webglSignatureMatchesTheValuesUsedForDmParams() {
        assertThat(BrowserFingerprint.webglSignature())
                .isEqualTo(BrowserFingerprint.VENDOR + "~" + BrowserFingerprint.RENDERER);
    }

    private static String pad(String base64) {
        int remainder = base64.length() % 4;
        return remainder == 0 ? base64 : base64 + "=".repeat(4 - remainder);
    }
}
