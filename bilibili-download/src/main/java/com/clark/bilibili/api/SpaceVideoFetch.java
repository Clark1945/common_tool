package com.clark.bilibili.api;

import java.util.List;

import com.clark.bilibili.api.dto.SpaceVideoResponse.VideoItem;
import com.clark.bilibili.guard.ValidationResult;

/**
 * 一次輪詢的結果：風控判斷 + 取到的影片清單（判斷非 OK 時為空）。
 */
public record SpaceVideoFetch(ValidationResult validation, List<VideoItem> videos) {

    public static SpaceVideoFetch failed(ValidationResult validation) {
        return new SpaceVideoFetch(validation, List.of());
    }
}