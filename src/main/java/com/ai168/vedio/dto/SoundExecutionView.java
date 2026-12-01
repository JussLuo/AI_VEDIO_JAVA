package com.ai168.vedio.dto;

import java.util.List;
import java.time.Instant;

/** 声音工作台的数据传输对象。 */
public record SoundExecutionView(
        String id, String workflowId, String status, Instant createdAt, List<SoundTaskView> tasks,
        String resultUrl, String errorMessage) {
}
