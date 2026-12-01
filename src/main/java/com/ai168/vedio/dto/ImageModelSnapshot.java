package com.ai168.vedio.dto;

/** 图片任务创建时冻结的提供商、模型和实际生成参数。 */
public record ImageModelSnapshot(
        String provider,
        String model,
        String size,
        String quality) {
}
