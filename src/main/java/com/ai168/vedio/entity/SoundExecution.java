package com.ai168.vedio.entity;

import java.time.Instant;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 声音工作台的持久化快照实体。 */
@Data
@NoArgsConstructor
public class SoundExecution {
    /** 声音批次标识。 */
    private String id;

    /** 所属工作流标识。 */
    private String workflowId;

    /** 所属项目标识。 */
    private String projectId;

    /** 幂等请求标识。 */
    private String requestId;

    /** 幂等参数快照。 */
    private String requestJson;

    /** 冻结声音计划快照。 */
    private String planJson;

    /** 批次执行状态。 */
    private String status;

    /** 成功成片文件名。 */
    private String outputPath;

    /** 公开中文错误。 */
    private String errorMessage;

    /** 创建时间。 */
    private Instant createdAt;

    /** 最后更新时间。 */
    private Instant updatedAt;

}
