package com.ai168.vedio.entity;

import java.time.Instant;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 声音工作台的持久化任务与依赖实体。 */
@Data
@NoArgsConstructor
public class SoundTask {
    /** 声音任务标识。 */
    private String id;

    /** 所属声音批次。 */
    private String executionId;

    /** 所属项目标识。 */
    private String projectId;

    /** 批次内逻辑键。 */
    private String taskKey;

    /** 对白音效配乐混音或成片类型。 */
    private String type;

    /** 任务执行状态。 */
    private String status;

    /** 公开文本提示词。 */
    private String text;

    /** 不可变模型及混音参数。 */
    private String parametersJson;

    /** 有序依赖任务标识。 */
    private String dependenciesJson;

    /** 成功内容复用指纹。 */
    private String fingerprint;

    /** 已提交供应商任务标识。 */
    private String providerTaskId;

    /** 成功托管文件名。 */
    private String outputPath;

    /** 公开中文错误。 */
    private String errorMessage;

    /** 是否复用成功结果。 */
    private Boolean reused;

    /** 失败是否允许明确重发。 */
    private Boolean retryable;

    /** 单任务认领令牌。 */
    private String claimToken;

    /** 任务认领时间。 */
    private Instant claimedAt;

    /** 拓扑执行顺序。 */
    private Integer sortOrder;

    /** 创建时间。 */
    private Instant createdAt;

    /** 最后更新时间。 */
    private Instant updatedAt;

}
