package com.ai168.vedio.entity;

import java.time.Instant;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 工作流实体，保存节点画布的版本与视口。 */
@Data
@NoArgsConstructor
public class Workflow {
    /** 工作流唯一标识。 */
    private String id;

    /** 所属项目标识。 */
    private String projectId;

    /** 工作流名称。 */
    private String name;

    /** 工作流图格式版本。 */
    private Integer schemaVersion;

    /** 乐观锁版本。 */
    private Long revision;

    /** 视口横坐标。 */
    private Double viewportX;

    /** 视口纵坐标。 */
    private Double viewportY;

    /** 视口缩放比例。 */
    private Double viewportZoom;

    /** 创建时间。 */
    private Instant createdAt;

    /** 最后更新时间。 */
    private Instant updatedAt;
}
