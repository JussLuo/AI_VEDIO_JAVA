package com.ai168.vedio.service;

/** 提交可能已被上游接受，禁止自动重试付费请求。 */
public class ImageSubmissionUncertainException extends RuntimeException {
    public ImageSubmissionUncertainException(String message) {
        super(message);
    }
}
