package com.ai168.vedio.service;

import com.ai168.vedio.dto.WorkflowInputReference;
import com.ai168.vedio.dto.WorkflowNodeView;
import com.ai168.vedio.dto.WorkflowShotInput;
import com.ai168.vedio.dto.ImageModelSnapshot;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** 生成任务的显式缺省值和组合参数校验，不调整用户已设置的不兼容参数。 */
@Component
public class WorkflowExecutionParameters {
    private final ImageGenerationClient imageClient;
    private final VideoModelCatalog videoModels;

    public WorkflowExecutionParameters(ImageGenerationClient imageClient, VideoModelCatalog videoModels) {
        this.imageClient = imageClient;
        this.videoModels = videoModels;
    }

    public Map<String, Object> normalize(WorkflowNodeView node, WorkflowShotInput shot, List<WorkflowInputReference> inputs) {
        Map<String, Object> config = new LinkedHashMap<>(node.config());
        if ("IMAGE".equals(node.type())) {
            config.putIfAbsent("resolution", "1K");
            config.putIfAbsent("aspectRatio", "16:9");
            config.putIfAbsent("outputFormat", "jpg");
            try {
                String provider = (String) config.get("provider");
                String model = (String) config.get("model");
                ImageModelSnapshot snapshot = provider == null && model == null
                        ? imageClient.snapshot((String) config.get("resolution"), (String) config.get("aspectRatio"))
                        : imageClient.snapshot(provider, model,
                                (String) config.get("resolution"), (String) config.get("aspectRatio"));
                config.put("provider", snapshot.provider());
                config.put("model", snapshot.model());
                if (snapshot.size() != null) {
                    config.put("size", snapshot.size());
                }
                if (snapshot.quality() != null) {
                    config.put("quality", snapshot.quality());
                }
            } catch (ResponseStatusException exception) {
                config.put("imageParameterError", exception.getReason() == null
                        ? "图片模型参数配置无效" : exception.getReason());
            }
        } else if ("VIDEO".equals(node.type())) {
            config.putIfAbsent("model", VideoModelCatalog.DEFAULT_MODEL);
            VideoModelCatalog.Definition definition = videoModels.definition((String) config.get("model"));
            int inheritedDuration = shot == null ? definition.defaultDuration() : shot.durationSeconds();
            if (!definition.durations().isEmpty()) {
                inheritedDuration = definition.nearestDuration(inheritedDuration);
            }
            config.putIfAbsent("durationSeconds", inheritedDuration);
            config.putIfAbsent("resolution", definition.defaultResolution());
            boolean tail = inputs.stream().anyMatch(input -> "lastFrame".equals(input.port()));
            String defaultRatio = "seedance-2.5".equals(config.get("model")) && tail
                    ? "adaptive" : definition.defaultAspectRatio();
            config.putIfAbsent("aspectRatio", defaultRatio);
            config.putIfAbsent("generateAudio", definition.supportsAudioControl());
            if (shot != null) {
                config.put("designDurationSeconds", shot.durationSeconds());
            }
        } else if ("RENDER".equals(node.type())) {
            // 与现有 FFmpeg 固定输出规格一致，仅用于预览和执行快照。
            config.put("width", 854);
            config.put("height", 480);
            config.put("fps", 24);
        }
        return Map.copyOf(config);
    }

    public String validate(WorkflowNodeView node, Map<String, Object> config, List<WorkflowInputReference> inputs) {
        if ("IMAGE".equals(node.type())) {
            if (inputs.size() > 14) {
                return "图片最多使用 14 张参考图";
            }
            return config.get("imageParameterError") instanceof String message ? message : null;
        }
        if (!"VIDEO".equals(node.type())) {
            return null;
        }
        String model = (String) config.get("model");
        if (!VideoModelCatalog.modelIds().contains(model)) {
            return "不支持的视频模型";
        }
        long first = count(inputs, "firstFrame");
        long last = count(inputs, "lastFrame");
        long reference = count(inputs, "referenceImage");
        if (first > 1 || last > 1 || reference > 1) {
            return "视频每个首帧、尾帧和参考图端口最多连接一个来源";
        }
        String error = videoModels.parameterError(model, config,
                new VideoModelCatalog.Inputs(first > 0, last > 0, reference > 0));
        if (error != null) {
            return error;
        }
        if ("runninghub".equals(videoModels.definition(model).provider())) {
            return videoModels.configurationError(model);
        }
        return null;
    }

    public int promptLimit(WorkflowNodeView node) {
        return "IMAGE".equals(node.type()) ? 12000
                : videoModels.definition((String) node.config().getOrDefault("model", VideoModelCatalog.DEFAULT_MODEL)).maxPromptLength();
    }

    public int promptMinimum(WorkflowNodeView node) {
        return "IMAGE".equals(node.type()) ? 1
                : videoModels.definition((String) node.config().getOrDefault("model", VideoModelCatalog.DEFAULT_MODEL)).minPromptLength();
    }

    private long count(List<WorkflowInputReference> inputs, String port) {
        return inputs.stream().filter(input -> port.equals(input.port())).count();
    }
}
