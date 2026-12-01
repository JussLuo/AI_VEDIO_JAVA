package com.ai168.vedio.dto;

import java.util.List;

/** 声音工作台的数据传输对象。 */
public record SoundPlan(
        String workflowId, Long workflowRevision, Long revision, List<SoundVoice> voices,
        List<SoundClip> clips, String musicPrompt, Double musicVolume, List<String> issues) {
}
