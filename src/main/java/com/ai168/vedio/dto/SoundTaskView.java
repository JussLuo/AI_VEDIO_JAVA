package com.ai168.vedio.dto;


/** 声音工作台的数据传输对象。 */
public record SoundTaskView(
        String id, String key, String type, String status, String text, String resultUrl,
        String errorMessage, Boolean reused, Boolean retryable) {
}
