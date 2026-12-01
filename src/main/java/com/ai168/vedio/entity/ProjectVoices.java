package com.ai168.vedio.entity;

import java.time.Instant;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 声音工作台的持久化快照实体。 */
@Data
@NoArgsConstructor
public class ProjectVoices {
    /** 所属项目标识。 */
    private String projectId;

    /** 角色声音数组快照。 */
    private String voicesJson;

    /** 最后更新时间。 */
    private Instant updatedAt;

}
