package com.ai168.vedio.service;

import lombok.Getter;

/** 上游视频错误只保留安全说明；暂时性查询失败允许继续受控轮询。 */
@Getter
public class VideoApiException extends RuntimeException {
    private final boolean retryable;

    public VideoApiException(String message, boolean retryable) {
        super(message);
        this.retryable = retryable;
    }
}
