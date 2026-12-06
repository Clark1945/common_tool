package com.clark.bilibili;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.clark.bilibili.config.MonitorProperties;

@SpringBootTest
class BilibiliDownloadApplicationTests {

    @Autowired
    private MonitorProperties properties;

    @Test
    void contextLoads() {
        assertThat(properties).isNotNull();
    }

    /**
     * 刻意不斷言具體秒數：輪詢間隔是預期會被反覆調整的參數，寫死會讓每次調參都弄壞測試。
     * 這裡要守住的是綁定機制本身，以及「jitter 不會大到讓基礎間隔失去意義」這個不變量
     * —— jitter 若大於等於 baseInterval，抖動後的間隔就可能被壓到下限值。
     */
    @Test
    void pollIntervalIsBoundFromConfig() {
        assertThat(properties.poll()).isNotNull();
        assertThat(properties.poll().baseInterval()).isNotNull().isGreaterThan(Duration.ZERO);
        assertThat(properties.poll().jitter()).isNotNull().isGreaterThanOrEqualTo(Duration.ZERO);
        assertThat(properties.poll().jitter()).isLessThan(properties.poll().baseInterval());
    }
}