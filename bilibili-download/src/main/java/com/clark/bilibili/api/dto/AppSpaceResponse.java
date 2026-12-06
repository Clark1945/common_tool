package com.clark.bilibili.api.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * app 端 /x/v2/space/archive/cursor 回應。
 * <p>
 * 欄位與 web 端的 {@link SpaceVideoResponse} 不同名但語意對應：
 * {@code ctime} 對 {@code created}、{@code param} 對 {@code aid}。
 * app 端另外多給了 {@code first_cid}，web 端要多打一次 pagelist 才拿得到 —— 那是 Phase 2
 * 取得播放位址時會用上的東西。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AppSpaceResponse(int code, String message, Data data) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Data(List<Item> item, @JsonProperty("has_next") boolean hasNext) {
    }

    /**
     * @param param     稿件 aid，app 端以字串形式給
     * @param ctime     秒級投稿時間，與 web 端的 created 同值
     * @param duration  片長（秒），web 端給的是 "02:11" 這種字串
     * @param firstCid  首個分P 的 cid
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Item(String bvid, String param, String title, long ctime, int duration, String author,
                       @JsonProperty("first_cid") long firstCid) {
    }
}