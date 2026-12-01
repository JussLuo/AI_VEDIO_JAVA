package com.ai168.vedio.entity;

import java.time.Instant;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 声音任务持久化供应商名额与明确限额退避状态。 */
@Data
@NoArgsConstructor
public class SoundQueueState {
    /** 所属声音逻辑任务标识。 */
    private String taskId;

    /** 是否已占用供应商生成名额。 */
    private Boolean holdsSlot;

    /** 本轮明确限额失败的自动退避次数。 */
    private Integer retryCount;

    /** 最早允许再次提交的时间。 */
    private Instant nextAttemptAt;
}
