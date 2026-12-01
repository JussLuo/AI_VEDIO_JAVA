package com.ai168.vedio.dto;

/** 一键重试的幂等请求标识，同一请求不会重复排队。 */
public record CreateSoundRetryRequest(String requestId) {
}
