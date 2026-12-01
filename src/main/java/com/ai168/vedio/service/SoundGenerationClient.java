package com.ai168.vedio.service;

/** 声音供应商只负责生成与查询，结果由后端托管。 */
public interface SoundGenerationClient {
    String submit(Request request);

    Prediction query(String taskId);

    /** 不可变的对白、音效或配乐生成参数。 */
    record Request(
            String type,
            String text,
            String voiceId,
            double speed,
            String emotion,
            double durationSeconds) {
    }

    /** 已规范化的供应商状态与结果地址。 */
    record Prediction(String status, String outputUrl, String errorMessage, boolean concurrencyLimited) {
        public Prediction(String status, String outputUrl, String errorMessage) {
            this(status, outputUrl, errorMessage, false);
        }
    }
}
