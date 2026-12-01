package com.ai168.vedio.service.impl;

import com.ai168.vedio.dto.ImageModelConfigurationView;
import com.ai168.vedio.dto.ImageModelConfigurationView.SizeOption;
import com.ai168.vedio.dto.ImageModelSnapshot;
import com.ai168.vedio.entity.ImageTask;
import com.ai168.vedio.service.ImageGenerationClient;
import com.ai168.vedio.service.ImageSubmissionRejectedException;
import com.ai168.vedio.service.ImageProviders;
import com.ai168.vedio.service.OpenAiImageClient;
import com.ai168.vedio.service.OpenAiImageParameters;
import com.ai168.vedio.service.ReplicateImageClient;
import com.ai168.vedio.service.RelayImageClient;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** 解析默认或节点所选图片能力，按任务冻结的提供商分发实际请求。 */
@Service
public class ImageGenerationClientImpl implements ImageGenerationClient {
    private final String provider;
    private final ReplicateImageClient replicate;
    private final OpenAiImageClient openAi;
    private final RelayImageClient relay;
    private final OpenAiImageParameters parameters;

    public ImageGenerationClientImpl(
            Environment environment,
            ReplicateImageClient replicate,
            OpenAiImageClient openAi,
            RelayImageClient relay,
            OpenAiImageParameters parameters) {
        this.provider = environment.getProperty("vedio.image-model.provider", "replicate").trim()
                .toLowerCase(Locale.ROOT);
        this.replicate = replicate;
        this.openAi = openAi;
        this.relay = relay;
        this.parameters = parameters;
    }

    @Override
    public String getProvider() {
        return provider;
    }

    @Override
    public String getModel() {
        return getModel(provider);
    }

    @Override
    public String getModel(String requestedProvider) {
        String model = switch (requestedProvider == null ? "" : requestedProvider) {
            case "openai" -> openAi.getModel();
            case "relay" -> relay.getModel();
            case "replicate" -> replicate.getModel();
            default -> throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "图片提供商配置无效");
        };
        if (!ImageProviders.validModel(requestedProvider, model)) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "本机图片模型配置无效");
        }
        return model;
    }

    @Override
    public boolean isConfigured() {
        return isConfigured(provider);
    }

    @Override
    public boolean isConfigured(String requestedProvider) {
        return switch (requestedProvider == null ? "" : requestedProvider) {
            case "openai" -> openAi.isConfigured();
            case "relay" -> relay.isConfigured();
            case "replicate" -> replicate.isConfigured();
            default -> false;
        };
    }

    @Override
    public ImageModelConfigurationView configuration() {
        return configuration(provider);
    }

    @Override
    public List<ImageModelConfigurationView> configurations() {
        return List.of(configuration("openai"), configuration("replicate"), configuration("relay"));
    }

    @Override
    public ImageModelConfigurationView configuration(String requestedProvider) {
        String currentModel = null;
        try {
            currentModel = getModel(requestedProvider);
        } catch (ResponseStatusException exception) {
            // 模型名称无效时只提供配置状态，不回显原始配置内容。
        }
        boolean configured = currentModel != null && isConfigured(requestedProvider);
        String message = configured ? null : switch (requestedProvider == null ? "" : requestedProvider) {
            case "openai" -> "本机 OpenAI 图片密钥、模型、服务或代理配置无效";
            case "relay" -> "本机中转站图片密钥、模型、服务或代理配置无效";
            case "replicate" -> "本机 Replicate 图片密钥、模型或服务配置无效";
            default -> "图片提供商仅支持 openai、replicate 或 relay";
        };
        List<SizeOption> sizes = new ArrayList<>();
        for (String resolution : OpenAiImageParameters.RESOLUTIONS) {
            for (String ratio : OpenAiImageParameters.RATIOS) {
                sizes.add(ImageProviders.isDirect(requestedProvider) ? parameters.resolve(resolution, ratio)
                        : new SizeOption(resolution, ratio, null, null));
            }
        }
        return new ImageModelConfigurationView(
                requestedProvider, currentModel, configured, message,
                ImageProviders.isDirect(requestedProvider) && parameters.validQuality(quality(requestedProvider))
                        ? quality(requestedProvider) : null,
                OpenAiImageParameters.RESOLUTIONS, OpenAiImageParameters.RATIOS,
                OpenAiImageParameters.FORMATS, List.copyOf(sizes));
    }

    @Override
    public ImageModelSnapshot snapshot(String resolution, String aspectRatio) {
        return snapshot(provider, getModel(), resolution, aspectRatio);
    }

    @Override
    public ImageModelSnapshot snapshot(
            String requestedProvider,
            String requestedModel,
            String resolution,
            String aspectRatio) {
        if (requestedProvider == null && requestedModel == null) {
            return snapshot(resolution, aspectRatio);
        }
        if (!ImageProviders.validModel(requestedProvider, requestedModel)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "图片提供商和模型必须同时提供有效的非空值");
        }
        String selectedModel = getModel(requestedProvider);
        if (!requestedModel.equals(selectedModel)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "图片节点所选模型与本机对应提供商配置不一致，请重新选择");
        }
        if ("replicate".equals(requestedProvider)) {
            return new ImageModelSnapshot(requestedProvider, selectedModel, null, null);
        }
        SizeOption option = parameters.resolve(resolution, aspectRatio);
        if (option.blockedReason() != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, option.blockedReason());
        }
        if (!parameters.validQuality(quality(requestedProvider))) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "本机 " + ImageProviders.label(requestedProvider) + " 图片质量配置无效");
        }
        return new ImageModelSnapshot(requestedProvider, selectedModel, option.size(), quality(requestedProvider));
    }

    @Override
    public Submission submit(ImageTask task, List<ReplicateImageClient.ImageData> images) {
        return switch (task.getProvider()) {
            case "openai" -> openAi.submit(task, images);
            case "relay" -> relay.submit(task, images);
            case "replicate" -> new Submission(replicate.submit(task, images), null, null);
            default -> throw new ImageSubmissionRejectedException("图片任务提供商快照无效");
        };
    }

    @Override
    public ReplicateImageClient.Prediction getPrediction(ImageTask task) {
        if (!"replicate".equals(task.getProvider())) {
            throw new ImageSubmissionRejectedException("直接交付的图片任务不使用预测查询");
        }
        return replicate.getPrediction(task.getPredictionId());
    }

    private String quality(String requestedProvider) {
        return "relay".equals(requestedProvider) ? relay.getQuality() : openAi.getQuality();
    }
}
