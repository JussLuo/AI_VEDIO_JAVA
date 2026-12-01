package com.ai168.vedio.dto;

import java.util.List;

/** 声音工作台的数据传输对象。 */
public record SoundPreview(
        String workflowId, Long planRevision, Integer clipCount, Integer dialogueTaskCount,
        Integer effectTaskCount, Integer musicTaskCount, Integer reusedTaskCount, List<String> blockedReasons) {
}
