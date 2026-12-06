package com.twitterhub.service;

/**
 * 只和「這一個帳號」有關的抓取問題(帳號不存在、被鎖定/停權、沒有任何貼文)，
 * 不代表系統壞了，所以不列入「連續失敗」告警的計數。
 */
public class AccountLevelFetchException extends GalleryDlException {
    public AccountLevelFetchException(String message) {
        super(message);
    }
}
