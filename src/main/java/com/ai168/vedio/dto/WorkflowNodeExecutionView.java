package com.ai168.vedio.dto;

/** 节点的持久化执行状态、底层任务引用及历史结果。 */
public record WorkflowNodeExecutionView(
        String id,
        String nodeKey,
        String type,
        Long nodeRevision,
        String title,
        String status,
        String taskType,
        String taskId,
        WorkflowResultView result,
        String errorMessage) {
}
