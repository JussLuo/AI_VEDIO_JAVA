package com.ai168.vedio.dto;

/** 创建视频任务请求。 */
public record CreateVideoTaskRequest(
        String assetId,
        String lastFrameAssetId,
        String referenceAssetId,
        String model,
        String prompt,
        Integer durationSeconds,
        String resolution,
        String aspectRatio,
        Boolean generateAudio,
        Long seed) {
    public CreateVideoTaskRequest(String assetId) {
        this(assetId, null, null, null, null, null, null, null, null, null);
    }
}
