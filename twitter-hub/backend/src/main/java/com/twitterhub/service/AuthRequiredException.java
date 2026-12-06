package com.twitterhub.service;

/** X 要求登入或拒絕了目前的憑證(gallery-dl 回報 AuthRequired)，或根本沒有可用憑證。 */
public class AuthRequiredException extends RuntimeException {
    public AuthRequiredException(String message) {
        super(message);
    }
}
