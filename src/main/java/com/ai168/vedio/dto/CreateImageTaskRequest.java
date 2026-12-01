package com.ai168.vedio.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/** 图片生成请求，仅允许模型真实支持的输入。 */
public record CreateImageTaskRequest(
        @NotBlank(message = "图片提示词不能为空")
        @Size(max = 12000, message = "图片提示词不能超过 12000 字符")
        @JsonDeserialize(using = ExactStringDeserializer.class)
        String prompt,
        @NotBlank(message = "图片分辨率不能为空")
        @JsonDeserialize(using = ExactStringDeserializer.class)
        String resolution,
        @NotBlank(message = "图片画幅不能为空")
        @JsonDeserialize(using = ExactStringDeserializer.class)
        String aspectRatio,
        @NotBlank(message = "图片输出格式不能为空")
        @JsonDeserialize(using = ExactStringDeserializer.class)
        String outputFormat,
        @NotNull(message = "参考素材列表不能为空")
        @Size(max = 14, message = "最多使用 14 张参考图")
        @JsonDeserialize(contentUsing = ExactStringDeserializer.class)
        List<@NotBlank(message = "参考素材标识不能为空") String> referenceAssetIds,
        @JsonDeserialize(using = ExactStringDeserializer.class)
        String shotId) {
}
