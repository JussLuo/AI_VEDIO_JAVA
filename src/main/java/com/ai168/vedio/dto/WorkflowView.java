package com.ai168.vedio.dto;

import java.time.Instant;
import java.util.List;

/** 工作流图的接口响应。 */
public record WorkflowView(
        Integer schemaVersion,
        String id,
        String projectId,
        String name,
        Long revision,
        Instant updatedAt,
        WorkflowViewport viewport,
        List<WorkflowNodeView> nodes,
        List<WorkflowEdgeRequest> edges) {
}
