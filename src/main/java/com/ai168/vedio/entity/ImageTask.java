package com.ai168.vedio.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.time.Instant;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 图片生成任务实体，保存模型输入快照及托管结果关联。 */
@Data
@NoArgsConstructor
public class ImageTask {
    /** 图片任务唯一标识。 */
    private String id;
    /** 所属项目标识。 */
    private String projectId;
    /** 生成素材关联的可选分镜标识。 */
    private String shotId;
    /** 创建时确定的图片提供商，历史任务默认为 Replicate。 */
    private String provider = "replicate";
    /** 创建时确定的模型名称。 */
    private String model;
    /** OpenAI 任务创建时冻结的明确像素尺寸，历史 Replicate 任务为空。 */
    private String size;
    /** OpenAI 任务创建时冻结的生成质量，历史 Replicate 任务为空。 */
    private String quality;
    /** 创建时确定的图片提示词。 */
    private String prompt;
    /** 创建时确定的图片分辨率。 */
    private String resolution;
    /** 创建时确定的图片画幅。 */
    private String aspectRatio;
    /** 创建时确定的图片输出格式。 */
    private String outputFormat;
    /** 有序参考素材标识的内部 JSON 快照。 */
    @JsonIgnore
    private String referenceAssetIdsJson;
    /** 用于同项目活动任务去重的输入摘要。 */
    @JsonIgnore
    private String inputHash;
    /** 持久化任务状态。 */
    private String status;
    /** Replicate 返回的预测任务标识，OpenAI 直接交付任务为空。 */
    private String predictionId;
    /** 成功后托管的原图素材标识。 */
    private String outputAssetId;
    /** 可公开的中文错误或待核对信息。 */
    private String errorMessage;
    /** 创建时间。 */
    private Instant createdAt;
    /** 最后更新时间。 */
    private Instant updatedAt;
}
