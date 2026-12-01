package com.ai168.vedio.dto;

import java.time.Instant;

/** 当前节点可以审阅的历史产物及其真实生成来源。 */
public record WorkflowResultCandidateView(
        String executionId,
        String nodeExecutionId,
        String nodeKey,
        Long nodeRevision,
        String title,
        Instant createdAt,
        String provider,
        String model,
        boolean reused,
        WorkflowResultView result,
        boolean selected,
        boolean selectable,
        String unavailableReason) {
}
