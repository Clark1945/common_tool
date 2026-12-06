package com.clark.bilibili.guard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.clark.bilibili.api.dto.AppSpaceResponse;
import com.clark.bilibili.api.dto.SpaceVideoResponse;
import com.clark.bilibili.api.dto.SpaceVideoResponse.VideoItem;

class ResponseValidatorTest {

    private final ResponseValidator validator = new ResponseValidator();

    private static SpaceVideoResponse response(int code, List<VideoItem> videos) {
        return response(code, "msg", videos);
    }

    private static SpaceVideoResponse response(int code, String message, List<VideoItem> videos) {
        SpaceVideoResponse.Data data = videos == null ? null
                : new SpaceVideoResponse.Data(new SpaceVideoResponse.VideoList(videos),
                        new SpaceVideoResponse.Page(1, 30, videos.size()));
        return new SpaceVideoResponse(code, message, data);
    }

    private static AppSpaceResponse appResponse(int code, List<AppSpaceResponse.Item> items) {
        return appResponse(code, "msg", items);
    }

    private static AppSpaceResponse appResponse(int code, String message, List<AppSpaceResponse.Item> items) {
        return new AppSpaceResponse(code, message, items == null ? null : new AppSpaceResponse.Data(items, false));
    }

    @Test
    void acceptsWellFormedResponse() {
        SpaceVideoResponse ok = response(0, List.of(new VideoItem("BV1xx", 1L, "標題", 1700000000L, "01:00", "up")));

        assertThat(validator.validate(200, "{\"code\":0}", ok).health()).isEqualTo(ApiHealth.OK);
    }

    @Test
    void treatsRiskControlCodesAsRateLimited() {
        for (int code : new int[] { -352, -412, -509, -799 }) {
            ValidationResult result = validator.validate(200, "{}", response(code, List.of()));
            assertThat(result.health()).as("業務碼 %d", code).isEqualTo(ApiHealth.RATE_LIMITED);
        }
    }

    @Test
    void treatsAuthCodesAsNeedsAttention() {
        for (int code : new int[] { -101, -111, -403, -404 }) {
            ValidationResult result = validator.validate(200, "{}", response(code, List.of()));
            assertThat(result.health()).as("業務碼 %d", code).isEqualTo(ApiHealth.NEEDS_ATTENTION);
        }
    }

    @Test
    void treatsHttp429AsRateLimited() {
        assertThat(validator.validate(429, "", null).health()).isEqualTo(ApiHealth.RATE_LIMITED);
    }

    @Test
    void treatsHttp403AsNeedsAttention() {
        assertThat(validator.validate(403, "", null).health()).isEqualTo(ApiHealth.NEEDS_ATTENTION);
    }

    @Test
    void detectsCaptchaPageEvenWhenHttpIs200() {
        ValidationResult result = validator.validate(200, "<html><body>请完成安全验证</body></html>", null);

        assertThat(result.health()).isEqualTo(ApiHealth.RATE_LIMITED);
        assertThat(result.reason()).contains("安全验证");
    }

    @Test
    void detectsHtmlResponseAsRiskPage() {
        assertThat(validator.validate(200, "<!DOCTYPE html><html></html>", null).health())
                .isEqualTo(ApiHealth.RATE_LIMITED);
    }

    @Test
    void flagsSchemaChangeWhenCodeIsZeroButPayloadMissing() {
        ValidationResult result = validator.validate(200, "{\"code\":0}", response(0, null));

        assertThat(result.health()).isEqualTo(ApiHealth.NEEDS_ATTENTION);
        assertThat(result.reason()).contains("vlist");
    }

    @Test
    void flagsUnparseableBodyAsNeedsAttention() {
        assertThat(validator.validate(200, "not json", null).health()).isEqualTo(ApiHealth.NEEDS_ATTENTION);
    }

    // --- 風控關鍵字的作用範圍 ---

    /**
     * 影片標題是 UP 主自由填的內容，出現「验证码」不代表被風控。
     * 曾經因為對整包 body 掃關鍵字，這種投稿會讓整輪輪詢被誤判成限流並觸發退避。
     */
    @Test
    void doesNotTreatRiskKeywordsInVideoTitlesAsRateLimited() {
        String body = """
                {"code":0,"message":"0","data":{"list":{"vlist":[
                  {"bvid":"BV1xx","title":"手把手教你破解验证码"}]}}}""";
        SpaceVideoResponse parsed = response(0,
                List.of(new VideoItem("BV1xx", 1L, "手把手教你破解验证码", 1700000000L, "01:00", "up")));

        assertThat(validator.validate(200, body, parsed).health()).isEqualTo(ApiHealth.OK);
    }

    @Test
    void doesNotTreatRiskKeywordsInAppVideoTitlesAsRateLimited() {
        String body = """
                {"code":0,"message":"0","data":{"item":[
                  {"bvid":"BV1xx","title":"聊聊平台的风控是怎么做的"}]}}""";
        AppSpaceResponse parsed = appResponse(0,
                List.of(new AppSpaceResponse.Item("BV1xx", "1", "聊聊平台的风控是怎么做的",
                        1700000000L, 131, "up", 42L)));

        assertThat(validator.validateApp(200, body, parsed).health()).isEqualTo(ApiHealth.OK);
    }

    /** message 是 B站給的狀態描述、不含使用者內容，掃它是安全的 —— 未知碼藉此仍能正確歸類成限流。 */
    @Test
    void treatsUnknownCodeWithRiskMessageAsRateLimited() {
        ValidationResult result = validator.validate(200, "{}", response(-9999, "请求被风控拦截", List.of()));

        assertThat(result.health()).isEqualTo(ApiHealth.RATE_LIMITED);
        assertThat(result.reason()).contains("风控");
    }

    @Test
    void stillFlagsUnknownCodeWithoutRiskMessageAsNeedsAttention() {
        ValidationResult result = validator.validate(200, "{}", response(-9999, "服务不可用", List.of()));

        assertThat(result.health()).isEqualTo(ApiHealth.NEEDS_ATTENTION);
        assertThat(result.reason()).contains("-9999");
    }

    /** 回 200、code 0、資料被抽掉，但 message 說被擋 —— 那是限流，退避就會恢復，不該誤報成 API 改版。 */
    @Test
    void treatsMissingPayloadWithRiskMessageAsRateLimited() {
        ValidationResult result = validator.validate(200, "{\"code\":0}", response(0, "安全验证", null));

        assertThat(result.health()).isEqualTo(ApiHealth.RATE_LIMITED);
        assertThat(result.reason()).contains("安全验证");
    }

    // --- app 端 ---

    @Test
    void acceptsWellFormedAppResponse() {
        AppSpaceResponse ok = appResponse(0,
                List.of(new AppSpaceResponse.Item("BV1xx", "1", "標題", 1700000000L, 131, "up", 42L)));

        assertThat(validator.validateApp(200, "{\"code\":0}", ok).health()).isEqualTo(ApiHealth.OK);
    }

    /**
     * -3 是 appkey / sign 失效，代表那組逆向來的憑證被停用了。
     * 這要告警並改走備援，退避重試沒有意義 —— 所以必須是 NEEDS_ATTENTION 而非 RATE_LIMITED。
     */
    @Test
    void treatsAppSignatureFailureAsNeedsAttention() {
        ValidationResult result = validator.validateApp(200, "{}", appResponse(-3, List.of()));

        assertThat(result.health()).isEqualTo(ApiHealth.NEEDS_ATTENTION);
        assertThat(result.reason()).contains("-3");
    }

    @Test
    void appliesTheSameRateLimitCodesToAppResponses() {
        for (int code : new int[] { -352, -412, -509, -799 }) {
            ValidationResult result = validator.validateApp(200, "{}", appResponse(code, List.of()));
            assertThat(result.health()).as("業務碼 %d", code).isEqualTo(ApiHealth.RATE_LIMITED);
        }
    }

    @Test
    void appliesTheSameHttpRulesToAppResponses() {
        assertThat(validator.validateApp(412, "{}", null).health()).isEqualTo(ApiHealth.RATE_LIMITED);
        assertThat(validator.validateApp(403, "{}", null).health()).isEqualTo(ApiHealth.NEEDS_ATTENTION);
    }

    /** 與 web 端同樣的取捨：結構變了要吵，不能靜默當成「沒有新片」。 */
    @Test
    void flagsAppSchemaChangeWhenItemMissing() {
        ValidationResult result = validator.validateApp(200, "{\"code\":0}", appResponse(0, null));

        assertThat(result.health()).isEqualTo(ApiHealth.NEEDS_ATTENTION);
        assertThat(result.reason()).contains("data.item");
    }
}
