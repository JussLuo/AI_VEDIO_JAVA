package com.ai168.vedio.dto;

import java.time.Instant;

/** 仅公开历史绑定的原任务状态与诊断，不公开配置和本机输出路径。 */
public record WorkflowTaskDetailView(
        String type,
        String id,
        String provider,
        String model,
        String status,
        String predictionId,
        Instant createdAt,
        Instant updatedAt,
        String errorMessage,
        WorkflowResultView result) {
}
