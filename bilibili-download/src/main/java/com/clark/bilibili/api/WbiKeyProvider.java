package com.clark.bilibili.api;

import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.clark.bilibili.api.dto.NavResponse;

/**
 * 取得並快取 WBI mixin_key。
 * <p>
 * B站每日更換 img_key / sub_key，因此快取設 6 小時就重新拉，
 * 遠比等到簽名失敗才處理來得省事。
 */
@Component
public class WbiKeyProvider {

    private static final Logger log = LoggerFactory.getLogger(WbiKeyProvider.class);
    private static final Duration CACHE_TTL = Duration.ofHours(6);

    private final RestClient restClient;

    private volatile String cachedMixinKey;
    private volatile Instant fetchedAt;

    public WbiKeyProvider(RestClient bilibiliRestClient) {
        this.restClient = bilibiliRestClient;
    }

    public synchronized String mixinKey() {
        if (cachedMixinKey != null && fetchedAt != null
                && Duration.between(fetchedAt, Instant.now()).compareTo(CACHE_TTL) < 0) {
            return cachedMixinKey;
        }
        cachedMixinKey = fetchMixinKey();
        fetchedAt = Instant.now();
        return cachedMixinKey;
    }

    /** 簽名被拒時呼叫，強制下次重新取 key。 */
    public synchronized void invalidate() {
        cachedMixinKey = null;
        fetchedAt = null;
    }

    private String fetchMixinKey() {
        NavResponse nav = restClient.get()
                .uri("/x/web-interface/nav")
                .retrieve()
                // 未登入時 nav 回 code=-101 且 HTTP 200，wbi_img 仍然有值，不能當成錯誤
                .onStatus(status -> status.value() == 401 || status.value() == 403, (req, res) -> {
                })
                .body(NavResponse.class);

        if (nav == null || nav.data() == null || nav.data().wbiImg() == null) {
            throw new IllegalStateException("nav 介面未回傳 wbi_img，無法取得簽名 key");
        }

        String imgKey = filenameOf(nav.data().wbiImg().imgUrl());
        String subKey = filenameOf(nav.data().wbiImg().subUrl());
        String mixinKey = WbiSigner.mixinKey(imgKey, subKey);

        log.info("已更新 WBI 簽名 key（img={}, sub={}）", imgKey, subKey);
        return mixinKey;
    }

    /** 從 https://i0.hdslb.com/bfs/wbi/{key}.png 取出 {key}。 */
    private static String filenameOf(String url) {
        if (url == null || url.isBlank()) {
            throw new IllegalStateException("wbi_img URL 為空");
        }
        String name = url.substring(url.lastIndexOf('/') + 1);
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }
}