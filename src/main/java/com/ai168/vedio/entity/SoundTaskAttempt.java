package com.ai168.vedio.entity;

import java.time.Instant;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 失败重试前归档的声音尝试快照，保留供应商任务与错误供人工核对。 */
@Data
@NoArgsConstructor
public class SoundTaskAttempt {
    /** 尝试历史标识。 */
    private String id;

    /** 所属声音逻辑任务标识。 */
    private String taskId;

    /** 被归档尝试的最终状态。 */
    private String status;

    /** 被归档的供应商任务标识。 */
    private String providerTaskId;

    /** 被归档尝试的托管文件名。 */
    private String outputPath;

    /** 被归档尝试的公开错误。 */
    private String errorMessage;

    /** 本次尝试开始时间。 */
    private Instant startedAt;

    /** 本次尝试最后状态更新时间。 */
    private Instant finishedAt;

    /** 归档时间，亦为下一次尝试的开始时间。 */
    private Instant archivedAt;
}
