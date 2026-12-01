package com.ai168.vedio.entity;

import java.time.Instant;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 工作流节点实体，逻辑键独立于数据库主键。 */
@Data
@NoArgsConstructor
public class WorkflowNode {
    /** 节点数据库主键，用于保留任务与结果关联。 */
    private String id;

    /** 所属工作流标识。 */
    private String workflowId;

    /** 工作流内稳定的节点逻辑键。 */
    private String nodeKey;

    /** 节点类型。 */
    private String type;

    /** 节点标题。 */
    private String title;

    /** 节点正文。 */
    private String content;

    /** 节点横坐标。 */
    private Double positionX;

    /** 节点纵坐标。 */
    private Double positionY;

    /** 节点配置的 JSON 文本。 */
    private String configJson;

    /** 节点输入版本，供后续执行结果校验。 */
    private Long revision;

    /** 既有输出是否已失效。 */
    private Boolean stale;

    /** 草稿、就绪或后续执行状态。 */
    private String status;

    /** 保留的最近输出类型。 */
    private String outputType;

    /** 保留的最近输出资源或任务标识。 */
    private String outputId;

    /** 是否已从当前图中软删除。 */
    private Boolean deleted;

    /** 节点在输入图中的顺序。 */
    private Integer sortOrder;

    /** 创建时间。 */
    private Instant createdAt;

    /** 最后更新时间。 */
    private Instant updatedAt;
}
