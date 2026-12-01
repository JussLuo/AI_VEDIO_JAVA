package com.ai168.vedio.dto;

/** 工作流连线，起点与终点均引用节点逻辑键。 */
public record WorkflowEdgeRequest(
        String id,
        String source,
        String target,
        String sourceHandle,
        String targetHandle) {
}
