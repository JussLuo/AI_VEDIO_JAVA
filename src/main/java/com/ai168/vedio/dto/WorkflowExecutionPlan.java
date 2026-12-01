package com.ai168.vedio.dto;

import java.util.List;

/** 预览与创建共用的规划结果。 */
public record WorkflowExecutionPlan(WorkflowExecutionPreview preview, List<WorkflowNodeInputSnapshot> snapshots) {
}
