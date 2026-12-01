package com.ai168.vedio.service;

import com.ai168.vedio.entity.ImageTask;
import com.ai168.vedio.service.ReplicateImageClient.ImageData;
import jakarta.annotation.PreDestroy;
import java.util.List;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** 独立读取中转站配置，复用OpenAI兼容协议并隔离密钥与代理。 */
@Component
public class RelayImageClient implements AutoCloseable {
    private final OpenAiImageClient delegate;

    public RelayImageClient(Environment environment, OpenAiImageParameters parameters) {
        this.delegate = new OpenAiImageClient(environment, parameters, "relay");
    }

    public String getModel() {
        return delegate.getModel();
    }

    public String getQuality() {
        return delegate.getQuality();
    }

    public boolean isConfigured() {
        return delegate.isConfigured();
    }

    public ImageGenerationClient.Submission submit(ImageTask task, List<ImageData> images) {
        return delegate.submit(task, images);
    }

    @PreDestroy
    @Override
    public void close() {
        delegate.close();
    }
}
