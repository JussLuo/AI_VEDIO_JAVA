package com.ai168.vedio.dto;

/** 已在同一事务中创建的下层数据库任务引用。 */
public record WorkflowTaskReference(String taskType, String taskId) {
}
