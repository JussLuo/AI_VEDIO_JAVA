package com.ai168.vedio.dto;

import java.util.List;

/** 无副作用的执行顺序、付费任务数量和阻断原因。 */
public record WorkflowExecutionPreview(
        String workflowId,
        Long revision,
        List<WorkflowExecutionStepView> steps,
        int imageTaskCount,
        int videoTaskCount,
        int renderTaskCount,
        List<String> blockedReasons) {
}
