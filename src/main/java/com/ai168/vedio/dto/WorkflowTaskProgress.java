package com.ai168.vedio.dto;

/** 下层状态映射为运行、成功、明确失败或待核对，不含外部提交操作。 */
public record WorkflowTaskProgress(String status, WorkflowResultView result, String errorMessage) {
}
