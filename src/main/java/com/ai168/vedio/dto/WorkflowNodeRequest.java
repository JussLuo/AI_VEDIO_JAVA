package com.ai168.vedio.dto;

import java.util.Map;

/** 工作流节点输入，id 为稳定逻辑键。 */
public record WorkflowNodeRequest(
        String id,
        String type,
        String title,
        String content,
        WorkflowPosition position,
        Map<String, Object> config) {
}
