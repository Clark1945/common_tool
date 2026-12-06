package com.twitterhub.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.nio.file.Path;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    @Value("${twitterhub.media.root-dir}")
    private String mediaRootDir;

    /** 把下載好的圖片/影片以靜態檔案的方式，用 /media/** 網址提供給前端讀取。 */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        String absolute = Path.of(mediaRootDir).toAbsolutePath().normalize().toUri().toString();
        registry.addResourceHandler("/media/**").addResourceLocations(absolute);
    }

    // CORS 設定已經移到 security/SecurityConfig.java 統一管理(加了 Spring Security 後
    // 要讓 CORS 生效必須在 SecurityFilterChain 裡設定，這裡的 WebMvc CORS 設定不會被套用)。
}
