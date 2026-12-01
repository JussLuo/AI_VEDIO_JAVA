package com.ai168.vedio.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 创建空工作流的请求。 */
public record CreateWorkflowRequest(
        @NotBlank(message = "工作流名称不能为空")
        @Size(max = 255, message = "工作流名称不能超过 255 字符") String name) {
}
