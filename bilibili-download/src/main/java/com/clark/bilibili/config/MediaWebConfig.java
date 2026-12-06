package com.clark.bilibili.config;

import java.nio.file.Path;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 供瀏覽器直接存取已下載的影片檔案（播放／下載）。
 * <p>
 * 刻意走 Spring 內建的靜態資源處理，而不是自己用 {@code InputStream} 寫一個 controller：
 * 免費換來 Range 請求支援（影片才能在瀏覽器裡拖動進度、續傳），以及
 * {@code PathResourceResolver} 內建的路徑跳脫防護，不必自己重寫一次
 * {@link com.clark.bilibili.download.DownloadedFileService#resolve} 已經做過的事。
 * <p>
 * 刻意用 {@code @Value} 直接讀屬性，而不是注入 {@link MonitorProperties}：這個類別實作
 * {@link WebMvcConfigurer}，會被 {@code @WebMvcTest} 之類的 web 切片測試自動撈進去，
 * 而 {@code @ConfigurationProperties} bean 在那種切片裡不一定被註冊，會讓不相干的
 * controller 測試也因為裝配不起來而失敗。{@code @Value} 只需要 Environment，兩種測試都吃得到。
 */
@Configuration
public class MediaWebConfig implements WebMvcConfigurer {

    /** 與 {@code FileController} 共用同一個前綴命名空間，讓已下載檔案相關的路徑都收在 /api/files 之下。 */
    private static final String PATH_PATTERN = "/api/files/media/**";

    private final String location;

    public MediaWebConfig(@Value("${monitor.download.output-dir:./downloads}") String outputDir) {
        String effective = StringUtils.hasText(outputDir) ? outputDir : "./downloads";
        Path root = Path.of(effective).toAbsolutePath().normalize();
        this.location = root.toUri().toString();
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler(PATH_PATTERN).addResourceLocations(location);
    }
}
