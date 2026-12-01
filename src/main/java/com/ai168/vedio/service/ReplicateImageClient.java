package com.ai168.vedio.service;

import com.ai168.vedio.entity.ImageTask;
import java.util.List;

/** 兼容 Nano Banana Pro 输入协议的 Replicate 图片客户端。 */
public interface ReplicateImageClient {
    String getModel();

    boolean isConfigured();

    String submit(ImageTask task, List<ImageData> images);

    Prediction getPrediction(String predictionId);

    /** 经后端校验的图片字节，不携带本机文件路径。 */
    record ImageData(byte[] bytes, String mimeType) {
        public ImageData {
            bytes = bytes.clone();
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }

        /** 读取受控字节长度，避免只为统计大小而复制图片。 */
        public int byteSize() {
            return bytes.length;
        }
    }

    /** 上游预测状态和单一图片交付地址，仅供后端下载使用。 */
    record Prediction(String status, String outputUrl) {
    }
}
