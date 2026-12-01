package com.ai168.vedio.service;

import com.ai168.vedio.dto.ImageModelConfigurationView;
import com.ai168.vedio.dto.ImageModelSnapshot;
import com.ai168.vedio.entity.ImageTask;
import java.util.List;

/** 图片提供商路由，兼容异步预测和直接返回图片两种交付方式。 */
public interface ImageGenerationClient {
    String getProvider();

    String getModel();

    String getModel(String provider);

    boolean isConfigured();

    boolean isConfigured(String provider);

    ImageModelConfigurationView configuration();

    ImageModelConfigurationView configuration(String provider);

    List<ImageModelConfigurationView> configurations();

    ImageModelSnapshot snapshot(String resolution, String aspectRatio);

    ImageModelSnapshot snapshot(
            String provider,
            String model,
            String resolution,
            String aspectRatio);

    Submission submit(ImageTask task, List<ReplicateImageClient.ImageData> images);

    ReplicateImageClient.Prediction getPrediction(ImageTask task);

    /** 提交交付二选一：预测标识或者经过校验的图片字节。 */
    record Submission(String predictionId, byte[] imageBytes, String mimeType) {
        public Submission {
            imageBytes = imageBytes == null ? null : imageBytes.clone();
        }

        @Override
        public byte[] imageBytes() {
            return imageBytes == null ? null : imageBytes.clone();
        }
    }
}
