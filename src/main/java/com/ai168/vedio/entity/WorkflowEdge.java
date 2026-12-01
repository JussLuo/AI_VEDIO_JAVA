package com.ai168.vedio.entity;

import java.time.Instant;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 工作流连线实体，端点引用稳定节点逻辑键。 */
@Data
@NoArgsConstructor
public class WorkflowEdge {
    /** 连线数据库主键。 */
    private String id;

    /** 所属工作流标识。 */
    private String workflowId;

    /** 工作流内稳定的连线逻辑键。 */
    private String edgeKey;

    /** 来源节点逻辑键。 */
    private String sourceKey;

    /** 目标节点逻辑键。 */
    private String targetKey;

    /** 来源输出端口。 */
    private String sourceHandle;

    /** 目标输入端口。 */
    private String targetHandle;

    /** 是否已从当前图中软删除。 */
    private Boolean deleted;

    /** 连线在输入图中的顺序。 */
    private Integer sortOrder;

    /** 创建时间。 */
    private Instant createdAt;

    /** 最后更新时间。 */
    private Instant updatedAt;
}
