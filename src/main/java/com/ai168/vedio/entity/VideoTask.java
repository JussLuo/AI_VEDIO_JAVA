package com.ai168.vedio.entity;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 视频生成任务实体，对应 video_tasks 数据表。 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class VideoTask {
    /** 任务唯一标识。 */
    private String id;
    /** 关联分镜标识。 */
    private String shotId;
    /** 可选首帧素材标识。 */
    private String assetId;
    /** 可选尾帧素材标识。 */
    private String lastFrameAssetId;
    /** 可选参考图素材标识。 */
    private String referenceAssetId;
    /** 本次生成的稳定模型标识，由目录确定提供商与接口。 */
    private String model;
    /** 本次生成使用的提示词快照。 */
    private String prompt;
    /** 本次生成使用的时长，单位秒。 */
    private Integer durationSeconds;
    /** 本次生成使用的分辨率。 */
    private String resolution;
    /** 本次生成使用的画幅比例。 */
    private String aspectRatio;
    /** 是否生成同步音频。 */
    private Boolean generateAudio;
    /** 可选随机种子。 */
    private Long seed;
    /** 任务状态。 */
    private String status;
    /** 提供商返回的任务标识，始终作为字符串保存。 */
    private String predictionId;
    /** 本地视频路径。 */
    private String outputPath;
    /** 不包含上游敏感内容的失败原因。 */
    private String errorMessage;
    /** 创建时间。 */
    private Instant createdAt;
    /** 最后更新时间。 */
    private Instant updatedAt;
}
