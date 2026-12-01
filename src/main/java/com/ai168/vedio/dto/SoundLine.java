package com.ai168.vedio.dto;


/** 声音工作台的数据传输对象。 */
public record SoundLine(
        String key, String roleKey, String text, Double startSeconds, Double endSeconds,
        String sourceLineKey, Boolean telephone, String emotion) {
}
