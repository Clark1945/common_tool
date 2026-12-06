package com.clark.bilibili.api.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * /x/web-interface/nav 回應，只取簽名需要的 wbi_img。
 * 未登入時 code 為 -101，但 wbi_img 仍會回傳，因此不檢查 code。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record NavResponse(int code, Data data) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Data(@JsonProperty("wbi_img") WbiImg wbiImg) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record WbiImg(@JsonProperty("img_url") String imgUrl, @JsonProperty("sub_url") String subUrl) {
    }
}