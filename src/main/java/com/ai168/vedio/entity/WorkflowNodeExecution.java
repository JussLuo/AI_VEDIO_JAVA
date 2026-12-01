package com.ai168.vedio.entity;

import java.time.Instant;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 节点执行实体，输入快照与已绑定底层任务不随画布编辑而改变。 */
@Data
@NoArgsConstructor
public class WorkflowNodeExecution {
    /** 节点执行唯一标识。 */
    private String id;

    /** 所属执行批次标识。 */
    private String executionId;

    /** 所属工作流标识，用于活动重叠检测。 */
    private String workflowId;

    /** 节点逻辑键。 */
    private String nodeKey;

    /** 创建时的节点类型。 */
    private String type;

    /** 创建时的节点输入版本。 */
    private Long nodeRevision;

    /** 创建时的节点标题。 */
    private String title;

    /** 持久化执行状态。 */
    private String status;

    /** 不可变的最终输入 JSON 快照。 */
    private String inputSnapshotJson;

    /** 已绑定的底层任务类型。 */
    private String taskType;

    /** 已绑定的底层任务标识，不得再次创建同一步骤的任务。 */
    private String taskId;

    /** 成功或复用结果类型。 */
    private String outputType;

    /** 成功或复用结果标识。 */
    private String outputId;

    /** 可公开的中文失败或待核对原因。 */
    private String errorMessage;

    /** 拓扑执行顺序。 */
    private Integer sortOrder;

    /** 创建时间。 */
    private Instant createdAt;

    /** 最后状态更新时间。 */
    private Instant updatedAt;
}
