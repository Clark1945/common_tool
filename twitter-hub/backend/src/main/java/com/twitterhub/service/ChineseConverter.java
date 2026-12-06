package com.twitterhub.service;

import com.ibm.icu.text.Transliterator;

/** 簡體轉繁體(ICU4J 的 Simplified-Traditional，字對字轉換，不處理兩岸用詞差異)。 */
final class ChineseConverter {

    // Transliterator 不是執行緒安全的，所以轉換時整個鎖起來；只在匯入字典時用，沒有效能問題
    private static final Transliterator S2T = Transliterator.getInstance("Simplified-Traditional");

    private ChineseConverter() {
    }

    static synchronized String toTraditional(String s) {
        return s == null || s.isEmpty() ? s : S2T.transliterate(s);
    }
}
