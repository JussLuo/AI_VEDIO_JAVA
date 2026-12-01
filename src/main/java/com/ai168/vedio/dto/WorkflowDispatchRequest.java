package com.ai168.vedio.dto;

import com.ai168.vedio.entity.WorkflowExecution;
import java.util.Map;

/** 同一快照批次中的最终来源结果，禁止从当前图重新构建输入。 */
public record WorkflowDispatchRequest(
        WorkflowExecution execution,
        WorkflowNodeInputSnapshot input,
        Map<String, WorkflowResultView> results) {
}
