package com.clark.bilibili.api.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * /x/space/wbi/arc/search 回應。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SpaceVideoResponse(int code, String message, Data data) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Data(VideoList list, Page page) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record VideoList(List<VideoItem> vlist) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Page(int pn, int ps, int count) {
    }

    /** created 是秒級的投稿時間戳。 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record VideoItem(String bvid, long aid, String title, long created, String length, String author) {
    }
}