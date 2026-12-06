package com.clark.bilibili.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

class AppSignerTest {

    private static Map<String, String> params() {
        // 刻意用非字典序放入，確認排序不是靠呼叫端維持
        Map<String, String> params = new LinkedHashMap<>();
        params.put("vmid", "946974");
        return params;
    }

    /**
     * 期望值是用 shell 獨立算出來的：
     * {@code printf '%s' 'appkey=testkey&ts=1700000000&vmid=946974testsec' | md5sum}
     * —— 在測試裡重算一次 md5 只會把實作的錯誤一起複製過來。
     */
    @Test
    void signsWithMd5OfSortedQueryPlusAppsec() {
        String query = AppSigner.sign(params(), "testkey", "testsec", 1700000000L);

        assertThat(query).isEqualTo(
                "appkey=testkey&ts=1700000000&vmid=946974&sign=24fc3e505d5feaf823cc00b1727212ee");
    }

    @Test
    void sortsParametersByKey() {
        Map<String, String> unsorted = new LinkedHashMap<>();
        unsorted.put("vmid", "1");
        unsorted.put("order", "pubdate");
        unsorted.put("ps", "20");

        String query = AppSigner.sign(unsorted, "k", "s", 100L);

        assertThat(query).startsWith("appkey=k&order=pubdate&ps=20&ts=100&vmid=1&sign=");
    }

    @Test
    void appendsAppkeyAndTimestampItself() {
        String query = AppSigner.sign(params(), "mykey", "s", 1234L);

        assertThat(query).contains("appkey=mykey").contains("ts=1234");
    }

    /** 空白要編成 %20 而非 +，與 WbiSigner 的理由相同：B站那側是照 %20 驗的。 */
    @Test
    void encodesSpacesAsPercent20() {
        Map<String, String> withSpace = new LinkedHashMap<>();
        withSpace.put("keyword", "hello world");

        assertThat(AppSigner.sign(withSpace, "k", "s", 1L)).contains("keyword=hello%20world");
    }

    @Test
    void producesLowercase32CharHexSignature() {
        String query = AppSigner.sign(params(), "k", "s", 1L);
        String sign = query.substring(query.indexOf("&sign=") + 6);

        assertThat(sign).hasSize(32).matches("[0-9a-f]{32}");
    }

    /** appsec 只參與計算、不出現在 query，這正是它無法從流量中取得的原因。 */
    @Test
    void neverLeaksAppsecIntoTheQuery() {
        assertThat(AppSigner.sign(params(), "k", "SUPERSECRET", 1L)).doesNotContain("SUPERSECRET");
    }
}