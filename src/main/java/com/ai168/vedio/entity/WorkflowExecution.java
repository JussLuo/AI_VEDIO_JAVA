package com.ai168.vedio.entity;

import java.time.Instant;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 工作流执行批次实体，完整画布快照只在创建时写入。 */
@Data
@NoArgsConstructor
public class WorkflowExecution {
    /** 执行批次唯一标识。 */
    private String id;

    /** 所属工作流标识。 */
    private String workflowId;

    /** 所属项目标识快照。 */
    private String projectId;

    /** 创建时的工作流输入版本。 */
    private Long workflowRevision;

    /** 用户提供的幂等请求标识。 */
    private String requestId;

    /** 批次持久化状态。 */
    private String status;

    /** 创建时的完整画布 JSON 快照。 */
    private String graphSnapshotJson;

    /** 创建时间。 */
    private Instant createdAt;

    /** 最后状态更新时间。 */
    private Instant updatedAt;
}
