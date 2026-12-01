package com.ai168.vedio.dto;

/** 工作流导出文件及响应元数据。 */
public record WorkflowExportFile(String filename, String contentType, byte[] content) {
}
