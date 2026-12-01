package com.ai168.vedio.dto;

import java.util.List;

/** 声音工作台的批次创建请求。 */
public record CreateSoundExecutionRequest(
        Long expectedRevision, List<String> videoNodeKeys, String requestId) {
}
