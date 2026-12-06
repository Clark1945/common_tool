package com.clark.bilibili.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * 輪詢用的排程執行緒池。
 * <p>
 * 預設只有單一執行緒，一個 UP 主的請求逾時就會卡住其他人，
 * 因此依 UP 主數量配置池大小，確保各自獨立。
 */
@Configuration
public class SchedulingConfig {

    @Bean
    TaskScheduler taskScheduler(MonitorProperties properties) {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(Math.max(2, properties.uploaders().size()));
        scheduler.setThreadNamePrefix("poller-");
        scheduler.setWaitForTasksToCompleteOnShutdown(true);
        scheduler.setAwaitTerminationSeconds(20);
        scheduler.initialize();
        return scheduler;
    }
}