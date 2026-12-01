package com.ai168.vedio.service;

import lombok.Getter;

/** 声音任务错误，区分可继续查询与提交结果不明。 */
@Getter
public class SoundApiException extends RuntimeException {
    /** 是否可以继续受控查询或下载。 */
    private final boolean retryable;
    /** 是否可能已经创建收费任务，必须先核对。 */
    private final boolean uncertain;
    /** 是否为明确未完成生成的供应商并发额度拒绝。 */
    private final boolean concurrencyLimited;

    public SoundApiException(String message, boolean retryable, boolean uncertain) {
        this(message, retryable, uncertain, false);
    }

    public SoundApiException(
            String message,
            boolean retryable,
            boolean uncertain,
            boolean concurrencyLimited) {
        super(message);
        this.retryable = retryable;
        this.uncertain = uncertain;
        this.concurrencyLimited = concurrencyLimited;
    }
}
