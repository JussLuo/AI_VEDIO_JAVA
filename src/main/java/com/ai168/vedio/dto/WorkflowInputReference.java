package com.ai168.vedio.dto;

/** 来源结果为空时，等待同一批次中对应来源节点的成功输出。 */
public record WorkflowInputReference(String sourceKey, String port, WorkflowResultView result) {
}
