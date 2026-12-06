package com.clark.bilibili.api;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * 一組 B站裝置識別。對應真實瀏覽器裡那幾個長期不變的 cookie。
 *
 * @param buvid3     主要裝置識別，啟用後才會被 space 端點接受
 * @param buvid4     與 buvid3 同批取得
 * @param bNut       buvid3 的產生時間（秒），與 buvid3 對不上會被判定為異常裝置
 * @param uuid       web 前端格式的 _uuid
 * @param buvidFp    瀏覽器指紋的 murmur3 hash，由前端算出後寫成 cookie
 * @param obtainedAt 取得時間，用來判斷是否該換一組
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DeviceIdentity(String buvid3, String buvid4, long bNut, String uuid, String buvidFp,
                             Instant obtainedAt) {

    /**
     * 組成請求要帶的 cookie 片段。
     * <p>
     * {@code buvid_fp} 在此欄位加入前存下的識別會是 null，這時就不帶 —— 帶一個空值比不帶更可疑。
     * 那些舊識別會在 30 天 MAX_AGE 到期後自然換掉。
     */
    public String cookieFragment() {
        String base = "buvid3=" + buvid3 + "; buvid4=" + buvid4 + "; b_nut=" + bNut + "; _uuid=" + uuid;
        return buvidFp == null || buvidFp.isBlank() ? base : base + "; buvid_fp=" + buvidFp;
    }
}
