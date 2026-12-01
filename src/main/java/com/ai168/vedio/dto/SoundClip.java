package com.ai168.vedio.dto;

import java.util.List;

/** 声音工作台的数据传输对象。 */
public record SoundClip(
        String videoNodeKey, String videoTaskId, Integer shotNumber, Double durationSeconds,
        List<SoundLine> lines, String effectsPrompt, Double effectsVolume) {
}
