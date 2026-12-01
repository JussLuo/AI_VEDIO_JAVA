package com.ai168.vedio.dto;

import java.util.Map;

/** 工作流节点响应，附带状态、版本和历史结果。 */
public record WorkflowNodeView(
        String id,
        String type,
        String title,
        String content,
        WorkflowPosition position,
        Map<String, Object> config,
        Long revision,
        Boolean stale,
        String status,
        WorkflowResultView result) {
}
