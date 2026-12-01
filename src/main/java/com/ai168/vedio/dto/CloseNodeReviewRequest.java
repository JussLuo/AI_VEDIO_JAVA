package com.ai168.vedio.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;

/** 用户核对原结果后结束本地记录，时间条件防止覆盖已更新的任务。 */
public record CloseNodeReviewRequest(
        @NotNull(message = "请明确确认已核对原任务的费用与结果")
        @AssertTrue(message = "请先核对原任务的费用与结果")
        @JsonDeserialize(using = ExactBooleanDeserializer.class)
        Boolean resultChecked,
        @NotNull(message = "请刷新原任务详情后再结束记录")
        Instant expectedTaskUpdatedAt) {
}
