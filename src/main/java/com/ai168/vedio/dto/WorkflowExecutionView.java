package com.ai168.vedio.dto;

import java.time.Instant;
import java.util.List;

/** 可独立查询的工作流执行批次。 */
public record WorkflowExecutionView(
        String id,
        String workflowId,
        Long workflowRevision,
        String requestId,
        String status,
        Instant createdAt,
        Instant updatedAt,
        List<WorkflowNodeExecutionView> nodeExecutions) {
}
