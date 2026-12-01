package com.ai168.vedio.dto;

import java.util.List;
import java.util.Map;

/** 不可变的单节点执行输入，包含最终提示词、参数、分镜与已复用来源。 */
public record WorkflowNodeInputSnapshot(
        String nodeKey,
        String type,
        String title,
        Long nodeRevision,
        String model,
        String prompt,
        Map<String, Object> config,
        WorkflowShotInput shot,
        List<WorkflowInputReference> inputs,
        List<String> dependsOn,
        WorkflowResultView reusableResult) {
}
