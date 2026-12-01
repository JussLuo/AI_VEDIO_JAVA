package com.ai168.vedio.service;

import com.ai168.vedio.entity.VideoTask;
import java.util.Map;

public interface ReplicateVideoClient {
    String submit(VideoTask task, Map<String, ImageData> images);

    Prediction getPrediction(String predictionId);

    record Prediction(String status, String outputUrl, String errorMessage) {
        public Prediction(String status, String outputUrl) {
            this(status, outputUrl, null);
        }
    }

    record ImageData(byte[] bytes, String mimeType) {
    }
}
