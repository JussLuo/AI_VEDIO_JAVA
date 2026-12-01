package com.ai168.vedio.dto;

import java.util.List;

/** 可移植的工作流导出内容，仅包含可编辑的输入。 */
public record WorkflowExportView(
        Integer schemaVersion,
        String name,
        WorkflowViewport viewport,
        List<WorkflowNodeRequest> nodes,
        List<WorkflowEdgeRequest> edges) {
}
