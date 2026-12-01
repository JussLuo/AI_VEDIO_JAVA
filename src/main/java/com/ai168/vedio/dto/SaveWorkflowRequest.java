package com.ai168.vedio.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.util.List;

/** 保存完整工作流或合并导入的输入。 */
public record SaveWorkflowRequest(
        @JsonDeserialize(using = ExactLongDeserializer.class)
        Long expectedRevision,
        @JsonDeserialize(using = ExactIntegerDeserializer.class)
        Integer schemaVersion,
        String name,
        WorkflowViewport viewport,
        List<WorkflowNodeRequest> nodes,
        List<WorkflowEdgeRequest> edges) {
}
