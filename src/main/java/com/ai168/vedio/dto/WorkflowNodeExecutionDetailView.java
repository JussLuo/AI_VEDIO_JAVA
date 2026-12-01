package com.ai168.vedio.dto;

import java.time.Instant;
import java.util.Map;

/** 独立于当前画布版本的节点历史、原任务和可执行的本地核对操作。 */
public record WorkflowNodeExecutionDetailView(
        String executionId,
        String workflowId,
        Long workflowRevision,
        WorkflowNodeExecutionView node,
        Instant createdAt,
        Instant updatedAt,
        String provider,
        String model,
        String prompt,
        Map<String, Object> parameters,
        WorkflowTaskDetailView task,
        WorkflowResultView result,
        String taskMessage,
        boolean canCloseReview,
        String closureBlockedReason) {
}
