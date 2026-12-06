package com.clark.bilibili.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ClientHintsTest {

    private static final String CHROME_131_WINDOWS =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/131.0.0.0 Safari/537.36";

    @Test
    void derivesBrandsFromChromeMajorVersion() {
        ClientHints hints = ClientHints.forUserAgent(CHROME_131_WINDOWS).orElseThrow();

        assertThat(hints.brands())
                .isEqualTo("\"Google Chrome\";v=\"131\", \"Chromium\";v=\"131\", \"Not_A Brand\";v=\"24\"");
    }

    /**
     * UA 說 131、sec-ch-ua 說別的版本，比兩者都不送更可疑。
     * 這裡確認換版本號時標頭會自動跟上，不會留下寫死的舊值。
     */
    @Test
    void brandsFollowTheUserAgentVersion() {
        ClientHints hints = ClientHints.forUserAgent(CHROME_131_WINDOWS.replace("Chrome/131", "Chrome/142"))
                .orElseThrow();

        assertThat(hints.brands()).contains("v=\"142\"").doesNotContain("131");
    }

    @Test
    void reportsDesktopWindowsForTheConfiguredUserAgent() {
        ClientHints hints = ClientHints.forUserAgent(CHROME_131_WINDOWS).orElseThrow();

        assertThat(hints.mobile()).isEqualTo("?0");
        assertThat(hints.platform()).isEqualTo("\"Windows\"");
    }

    @Test
    void platformFollowsTheUserAgentOperatingSystem() {
        ClientHints mac = ClientHints.forUserAgent(
                "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) "
                        + "Chrome/131.0.0.0 Safari/537.36").orElseThrow();

        assertThat(mac.platform()).isEqualTo("\"macOS\"");
    }

    @Test
    void marksMobileUserAgents() {
        ClientHints android = ClientHints.forUserAgent(
                "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) "
                        + "Chrome/131.0.0.0 Mobile Safari/537.36").orElseThrow();

        assertThat(android.mobile()).isEqualTo("?1");
        assertThat(android.platform()).isEqualTo("\"Android\"");
    }

    /**
     * Firefox、Safari 本來就不送這三個標頭，硬送反而是破綻，
     * 因此非 Chromium 系的 UA 必須得到「完全不送」的結果。
     */
    @Test
    void yieldsNothingForNonChromiumUserAgents() {
        assertThat(ClientHints.forUserAgent(
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:133.0) Gecko/20100101 Firefox/133.0"))
                .isEmpty();
        assertThat(ClientHints.forUserAgent(null)).isEmpty();
    }
}
