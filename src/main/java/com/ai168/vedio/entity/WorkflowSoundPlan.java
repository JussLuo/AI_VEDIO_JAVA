package com.ai168.vedio.entity;

import java.time.Instant;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 声音工作台的持久化快照实体。 */
@Data
@NoArgsConstructor
public class WorkflowSoundPlan {
    /** 所属工作流标识。 */
    private String workflowId;

    /** 独立声音版本。 */
    private Long revision;

    /** 声音计划完整快照。 */
    private String planJson;

    /** 最后更新时间。 */
    private Instant updatedAt;

}
