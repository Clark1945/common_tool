package com.clark.bilibili.guard;

import java.util.Set;

import org.springframework.stereotype.Component;

import com.clark.bilibili.api.dto.AppSpaceResponse;
import com.clark.bilibili.api.dto.SpaceVideoResponse;

/**
 * 判斷 API 回應是正常資料、風控頁面，還是需要人工處理的狀況。
 * <p>
 * B站不一定老實回 429，因此三個依據都要看：HTTP 狀態碼、JSON schema、內容關鍵字。
 * 三者的<b>順序是刻意的</b>，理由見 {@link #RISK_KEYWORDS}。
 */
@Component
public class ResponseValidator {

    /** 明確代表限流／風控的業務碼。 */
    private static final Set<Integer> RATE_LIMIT_CODES = Set.of(
            -352,  // 风控校验失败
            -412,  // 请求被拦截
            -509,  // 请求过于频繁
            -799   // 请求过于频繁，请稍后再试
    );

    /**
     * 代表憑證或權限問題的業務碼，退避重試沒有意義。
     * <p>
     * {@code -3} 與 {@code -400} 是 app 端特有的：前者代表 appkey / sign 有問題，
     * 多半意味著那組逆向來的憑證被停用了 —— 那要告警並改走備援，不是退避。
     */
    private static final Set<Integer> ATTENTION_CODES = Set.of(
            -3,    // api 校验密匙错误（app 端 appkey / sign 失效）
            -101,  // 账号未登录
            -111,  // csrf 校验失败
            -400,  // 请求错误
            -403,  // 访问权限不足
            -404   // 啥都木有
    );

    /**
     * 風控頁面常見特徵字串。
     * <p>
     * <b>只掃兩個地方：無法解析的原始回應，以及頂層的 {@code message} 欄位。</b>
     * 絕不掃整包 body —— body 裡有 UP 主的影片標題，而標題是使用者可以自由填的內容。
     * 曾經因為掃整包，任何一部片名含「验证码」「风控」的投稿都會讓整輪輪詢被誤判成限流，
     * 接著觸發退避甚至連續失敗告警，實際上 API 完全正常。
     * <p>
     * 這個掃描的原始用途是分辨「被導去驗證頁」與「API 改版」，而那兩者都表現為
     * <b>解析不出預期結構</b>。一旦 body 成功解析成 DTO，業務碼與 schema 就是更可靠的判準，
     * 關鍵字比對在那條路徑上只剩誤判的能力，沒有辨識的價值。
     */
    private static final Set<String> RISK_KEYWORDS = Set.of(
            "验证码", "驗證碼", "captcha", "geetest", "风控", "風控", "安全验证"
    );

    /** web 端 /x/space/wbi/arc/search 的判讀。 */
    public ValidationResult validate(int httpStatus, String rawBody, SpaceVideoResponse parsed) {
        ValidationResult http = checkHttpStatus(httpStatus);
        if (http != null) {
            return http;
        }
        if (parsed == null) {
            return classifyUnparseable(rawBody, "回應");
        }
        ValidationResult business = checkBusinessCode(parsed.code(), parsed.message());
        if (business != null) {
            return business;
        }

        // code 為 0 但結構缺欄位，多半是 API 改版，需要人工確認
        if (parsed.data() == null || parsed.data().list() == null || parsed.data().list().vlist() == null) {
            return missingPayload("data.list.vlist", parsed.message());
        }
        return ValidationResult.ok();
    }

    /**
     * app 端 /x/v2/space/archive/cursor 的判讀。
     * <p>
     * HTTP 層與業務碼的規則與 web 端共用，差別只在 schema：app 端的清單在 {@code data.item}。
     */
    public ValidationResult validateApp(int httpStatus, String rawBody, AppSpaceResponse parsed) {
        ValidationResult http = checkHttpStatus(httpStatus);
        if (http != null) {
            return http;
        }
        if (parsed == null) {
            return classifyUnparseable(rawBody, "app 端回應");
        }
        ValidationResult business = checkBusinessCode(parsed.code(), parsed.message());
        if (business != null) {
            return business;
        }

        // 與 web 端同樣的取捨：寧可誤報也不要把「結構變了」靜默當成沒有新片。
        // 副作用是完全沒有投稿的 UP 主會被判成需人工介入 —— 那不是本服務的使用情境。
        if (parsed.data() == null || parsed.data().item() == null) {
            return missingPayload("data.item", parsed.message());
        }
        return ValidationResult.ok();
    }

    /** HTTP 狀態碼，兩條路徑共用。回傳 null 代表這一層沒問題。 */
    private ValidationResult checkHttpStatus(int httpStatus) {
        if (httpStatus == 429 || httpStatus == 412) {
            return ValidationResult.rateLimited("HTTP " + httpStatus);
        }
        if (httpStatus == 401 || httpStatus == 403) {
            return ValidationResult.needsAttention("HTTP " + httpStatus + "，可能是憑證失效");
        }
        if (httpStatus < 200 || httpStatus >= 300) {
            return ValidationResult.rateLimited("非預期 HTTP " + httpStatus);
        }
        return null;
    }

    /**
     * HTTP 2xx 但解析不出預期結構時，分辨是「被導去驗證頁」還是「API 改版／回應損毀」。
     * <p>
     * 這是唯一會掃整包內容的地方，而且成立的前提正是它<b>不是</b>一份正常的 API 回應 ——
     * 既然如此，裡面就不會有 UP 主填的影片標題可供誤判。
     */
    private ValidationResult classifyUnparseable(String rawBody, String label) {
        if (rawBody != null) {
            String keyword = riskKeyword(rawBody);
            if (keyword != null) {
                return ValidationResult.rateLimited(label + "含風控關鍵字：" + keyword);
            }
            // 回 HTML 而非 JSON 通常是被導到驗證頁
            if (rawBody.stripLeading().startsWith("<")) {
                return ValidationResult.rateLimited(label + "是 HTML 而非 JSON，疑似驗證頁");
            }
        }
        return ValidationResult.needsAttention(label + "無法解析為預期的 JSON 結構");
    }

    /** 業務碼分類，兩條路徑共用。回傳 null 代表 code 為 0。 */
    private ValidationResult checkBusinessCode(int code, String message) {
        if (RATE_LIMIT_CODES.contains(code)) {
            return ValidationResult.rateLimited("業務碼 " + code + "：" + message);
        }
        if (ATTENTION_CODES.contains(code)) {
            return ValidationResult.needsAttention("業務碼 " + code + "：" + message);
        }
        if (code != 0) {
            // 未知的碼還有一次機會被正確歸類：message 是 B站給的狀態描述、不含使用者內容，
            // 掃它是安全的。B站新增限流碼時這條能讓服務直接退避，而不是誤報成 API 改版。
            String keyword = riskKeyword(message);
            if (keyword != null) {
                return ValidationResult.rateLimited("業務碼 " + code + " 含風控關鍵字「" + keyword + "」：" + message);
            }
            return ValidationResult.needsAttention("未知業務碼 " + code + "：" + message);
        }
        return null;
    }

    /**
     * {@code code=0} 卻沒有資料欄位。預設判成 API 改版，但 {@code message} 帶風控字樣時
     * 改判限流 —— 這種「回 200、code 0、資料被抽掉」正是被擋掉時可能的樣子，
     * 誤報成改版會讓一個退避就能恢復的問題去打擾人。
     */
    private ValidationResult missingPayload(String schemaHint, String message) {
        String keyword = riskKeyword(message);
        if (keyword != null) {
            return ValidationResult.rateLimited(
                    "code=0 但缺少 " + schemaHint + "，且訊息含風控關鍵字「" + keyword + "」：" + message);
        }
        return ValidationResult.needsAttention("code=0 但缺少 " + schemaHint + "，API 結構可能已變動");
    }

    /** 回傳命中的風控關鍵字，沒有命中則為 null。 */
    private static String riskKeyword(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        String lower = text.toLowerCase();
        for (String keyword : RISK_KEYWORDS) {
            if (lower.contains(keyword.toLowerCase())) {
                return keyword;
            }
        }
        return null;
    }
}
