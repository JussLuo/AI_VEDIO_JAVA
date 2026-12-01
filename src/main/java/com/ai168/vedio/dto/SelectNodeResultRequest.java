package com.ai168.vedio.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** 根据原执行记录选用已有产物，不接受客户端提供的媒体地址。 */
public record SelectNodeResultRequest(
        /** 原生成批次标识。 */
        @NotBlank(message = "请选择结果所属的执行批次")
        @Pattern(regexp = "[A-Za-z0-9_-]{1,80}", message = "执行批次标识无效")
        @JsonDeserialize(using = ExactStringDeserializer.class)
        String executionId,
        /** 原节点执行记录标识。 */
        @NotBlank(message = "请选择历史节点结果")
        @Pattern(regexp = "[A-Za-z0-9_-]{1,80}", message = "历史节点标识无效")
        @JsonDeserialize(using = ExactStringDeserializer.class)
        String nodeExecutionId,
        /** 当前工作流版本，不能使用原生成批次的版本代替。 */
        @NotNull(message = "请提供当前工作流版本")
        @Min(value = 1, message = "工作流版本必须为正整数")
        @JsonDeserialize(using = ExactLongDeserializer.class)
        Long expectedRevision) {
}
