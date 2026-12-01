package com.ai168.vedio.entity;

import java.time.Instant;
import lombok.Data;

/** 声音批量重试的幂等排队记录。 */
@Data
public class SoundRetryRequest {
    /** 所属声音批次标识。 */
    private String executionId;

    /** 用户本次操作的幂等标识。 */
    private String requestId;

    /** 本次真正重新排队的任务标识快照。 */
    private String taskIdsJson;

    /** 排队请求创建时间。 */
    private Instant createdAt;
}
