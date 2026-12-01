package com.ai168.vedio.service;

/** 配置缺失或上游明确拒绝，确认本次未获得有效预测任务。 */
public class ImageSubmissionRejectedException extends RuntimeException {
    public ImageSubmissionRejectedException(String message) {
        super(message);
    }
}
