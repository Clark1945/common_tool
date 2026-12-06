package com.twitterhub.dto;

import com.twitterhub.entity.MediaType;

/** 從 gallery-dl 輸出解析出的單一媒體項目(尚未下載)。 */
public class FetchedMedia {
    public MediaType type;
    public String sourceUrl;
    public String thumbnailUrl;
    public Integer width;
    public Integer height;
}
