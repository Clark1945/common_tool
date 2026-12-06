package com.twitterhub.service;

public class GalleryDlException extends RuntimeException {
    public GalleryDlException(String message) {
        super(message);
    }

    public GalleryDlException(String message, Throwable cause) {
        super(message, cause);
    }
}
