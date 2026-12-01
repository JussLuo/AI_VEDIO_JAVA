package com.ai168.vedio.service;

import com.ai168.vedio.dto.VideoModelConfigurationView;
import java.net.URI;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** 集中定义模型的实际接口能力，并公开不含密钥的本机状态。 */
@Component
public class VideoModelCatalog {
    /** 仅用于新建请求的默认型号，旧任务缺少参数仍走历史兼容路径。 */
    public static final String DEFAULT_MODEL = "rh-kling2.5-pro";
    public static final String RH_KEY_PROPERTY = "vedio.video-model.runninghub.api-key";
    public static final String RH_BASE_PROPERTY = "vedio.video-model.runninghub.base-url";
    public static final String RH_BASE_DEFAULT = "https://www.runninghub.cn";
    private static final List<String> SEED_RATIOS = List.of(
            "16:9", "4:3", "1:1", "3:4", "9:16", "21:9", "9:21", "adaptive");
    private static final List<String> SEED25_RATIOS = List.of(
            "16:9", "4:3", "1:1", "3:4", "9:16", "21:9", "adaptive");
    private static final Map<String, Definition> DEFINITIONS = createDefinitions();
    private final Environment environment;

    public VideoModelCatalog(Environment environment) {
        this.environment = environment;
    }

    private static Map<String, Definition> createDefinitions() {
        Map<String, Definition> definitions = new LinkedHashMap<>();
        List<Definition> entries = List.of(
                new Definition("seedance-2.0", "Seedance 2.0", "replicate", List.of(), 15,
                        List.of("480p", "720p", "1080p", "4k"), SEED_RATIOS,
                        5, "480p", "16:9", false, true, true, true, 1, 4000, ""),
                new Definition("seedance-2.5", "Seedance 2.5", "replicate", List.of(), 30,
                        List.of("480p", "720p"), SEED25_RATIOS,
                        5, "480p", "16:9", false, true, true, true, 1, 4000, ""),
                new Definition("rh-wan2.2", "万相 2.2 · RunningHub", "runninghub", List.of(5, 8), 8,
                        List.of("832x480", "480x832", "1280x720", "720x1280", "1920x1024", "1024x1920", "auto"),
                        List.of("adaptive"), 5, "1280x720", "adaptive",
                        true, true, false, false, 1, 20000, "画幅由输出尺寸决定；支持5/8秒，提交实际尺寸与秒数"),
                new Definition("rh-hailuo2.3-fast", "海螺 2.3 Fast · RunningHub", "runninghub", List.of(6, 10), 10,
                        List.of("model-default"), List.of("adaptive"), 6, "model-default", "adaptive",
                        true, false, false, false, 5, 2000, "接口固定768P，画幅由首图决定"),
                new Definition("rh-kling2.5-std", "可灵 2.5 Turbo 标准 · RunningHub", "runninghub", List.of(5, 10), 10,
                        List.of("model-default"), List.of("adaptive"), 5, "model-default", "adaptive",
                        true, false, false, false, 1, 2000, "标准版固定输出档，画幅由首图决定"),
                new Definition("rh-kling2.5-pro", "可灵 2.5 Turbo 专业 · RunningHub", "runninghub", List.of(5, 10), 10,
                        List.of("model-default"), List.of("adaptive"), 5, "model-default", "adaptive",
                        true, true, false, false, 1, 2000, "输出规格由接口决定，支持可选尾帧"));
        for (Definition entry : entries) {
            definitions.put(entry.model(), entry);
        }
        return Collections.unmodifiableMap(definitions);
    }

    public static Set<String> modelIds() {
        return DEFINITIONS.keySet();
    }

    public static Set<String> allResolutions() {
        return Set.of("480p", "720p", "1080p", "4k", "832x480", "480x832", "1280x720",
                "720x1280", "1920x1024", "1024x1920", "auto", "model-default");
    }

    public Definition definition(String model) {
        Definition definition = DEFINITIONS.get(model);
        if (definition == null) {
            throw new IllegalArgumentException("不支持的视频模型");
        }
        return definition;
    }

    public List<VideoModelConfigurationView> configurations() {
        return DEFINITIONS.values().stream().map(definition -> {
            String error = configurationError(definition.model());
            return new VideoModelConfigurationView(
                    definition.model(), definition.label(), definition.provider(), error == null, error,
                    definition.durations(), definition.maxDuration(), definition.resolutions(), definition.aspectRatios(),
                    definition.defaultDuration(), definition.defaultResolution(), definition.defaultAspectRatio(),
                    definition.requiresImage(), definition.supportsLastFrame(), definition.supportsAudioControl(),
                    definition.supportsSeed(), definition.minPromptLength(), definition.maxPromptLength(),
                    definition.outputHint());
        }).toList();
    }

    public boolean isConfigured(String model) {
        return configurationError(model) == null;
    }

    public String configurationError(String model) {
        Definition definition = definition(model);
        if ("runninghub".equals(definition.provider())) {
            if (runningHubKey(environment).isBlank()) {
                return "RunningHub尚未填写企业级-共享API Key，请在本机配置或RUNNINGHUB_API_KEY中填写";
            }
            if (!validRootUrl(environment.getProperty(RH_BASE_PROPERTY, RH_BASE_DEFAULT))) {
                return "RunningHub基础地址须为不含路径、鉴权、查询或片段的HTTP/HTTPS站点根地址";
            }
            return null;
        }
        return environment.getProperty("vedio.video-model.api-token", "").isBlank()
                ? "Replicate尚未配置视频API Token" : null;
    }

    public static String runningHubKey(Environment environment) {
        String configured = environment.containsProperty(RH_KEY_PROPERTY)
                ? environment.getProperty(RH_KEY_PROPERTY, "") : environment.getProperty("RUNNINGHUB_API_KEY", "");
        return configured.trim();
    }

    private static boolean validRootUrl(String value) {
        try {
            URI uri = URI.create(value);
            return Set.of("http", "https").contains(uri.getScheme()) && uri.getHost() != null
                    && uri.getUserInfo() == null && uri.getQuery() == null && uri.getFragment() == null
                    && (uri.getPath().isEmpty() || "/".equals(uri.getPath()));
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    public String partialParameterError(String model, Map<String, Object> parameters) {
        return partialError(model, parameters);
    }

    /** 保存未连线的草稿时，只校验用户明确提供的参数，不校验密钥或素材。 */
    public static String partialError(String model, Map<String, Object> parameters) {
        Definition definition = DEFINITIONS.get(model);
        if (definition == null) {
            return "不支持的视频模型";
        }
        Object duration = parameters.get("durationSeconds");
        if (duration != null && (!(duration instanceof Number number)
                || number.doubleValue() != number.longValue() || number.longValue() < 1
                || number.longValue() > definition.maxDuration() || !definition.acceptsDuration(number.intValue()))) {
            String allowed = definition.durations().isEmpty() ? "1到" + definition.maxDuration()
                    : String.join("、", definition.durations().stream().map(String::valueOf).toList());
            return definition.label() + "仅支持" + allowed + "秒";
        }
        Object resolution = parameters.get("resolution");
        if (resolution != null && !definition.resolutions().contains(resolution)) {
            return definition.label() + "仅支持" + String.join("、", definition.resolutions()) + "分辨率";
        }
        Object ratio = parameters.get("aspectRatio");
        if (ratio != null && !definition.aspectRatios().contains(ratio)) {
            return definition.label() + "画幅由接口输入或输出尺寸决定，请选择支持的画幅";
        }
        Object prompt = parameters.get("prompt");
        if (parameters.containsKey("prompt") && (!(prompt instanceof String text) || text.isBlank()
                || text.length() < definition.minPromptLength() || text.length() > definition.maxPromptLength())) {
            return definition.label() + "提示词须为" + definition.minPromptLength()
                    + "到" + definition.maxPromptLength() + "字符";
        }
        if (!definition.supportsAudioControl() && Boolean.TRUE.equals(parameters.get("generateAudio"))) {
            return definition.label() + "接口未提供音频生成开关";
        }
        if (!definition.supportsSeed() && parameters.get("seed") != null) {
            return definition.label() + "接口未提供随机种子字段";
        }
        return null;
    }

    public String parameterError(String model, Map<String, Object> parameters, Inputs inputs) {
        String error = partialError(model, parameters);
        if (error != null) {
            return error;
        }
        Definition definition = definition(model);
        if (!(parameters.get("durationSeconds") instanceof Number)
                || !(parameters.get("resolution") instanceof String)
                || !(parameters.get("aspectRatio") instanceof String)) {
            return "视频须明确提供时长、分辨率和画幅";
        }
        if (inputs.last() && !inputs.first() || inputs.reference() && (inputs.first() || inputs.last())) {
            return "首尾帧与参考图模式互斥，尾帧必须提供首帧";
        }
        if (definition.requiresImage() && !inputs.first() && !inputs.reference()) {
            return definition.label() + "图生视频必须提供首帧或单张参考图片";
        }
        if (inputs.last() && !definition.supportsLastFrame()) {
            return definition.label() + "不支持尾帧图片";
        }
        if ("seedance-2.5".equals(model) && inputs.last() && !"adaptive".equals(parameters.get("aspectRatio"))) {
            return "Seedance 2.5 尾帧模式必须使用adaptive画幅";
        }
        return null;
    }

    /** 只记录端口是否存在，资源归属仍由原有素材服务校验。 */
    public record Inputs(boolean first, boolean last, boolean reference) {
    }

    /** 对应已读取的模型接口能力；列表与默认值均为不可变数据。 */
    public record Definition(
            String model,
            String label,
            String provider,
            List<Integer> durations,
            int maxDuration,
            List<String> resolutions,
            List<String> aspectRatios,
            int defaultDuration,
            String defaultResolution,
            String defaultAspectRatio,
            boolean requiresImage,
            boolean supportsLastFrame,
            boolean supportsAudioControl,
            boolean supportsSeed,
            int minPromptLength,
            int maxPromptLength,
            String outputHint) {
        public boolean acceptsDuration(int duration) {
            return duration >= 1 && duration <= maxDuration && (durations.isEmpty() || durations.contains(duration));
        }

        public int nearestDuration(int duration) {
            if (durations.isEmpty()) {
                return Math.max(1, Math.min(duration, maxDuration));
            }
            return durations.stream().min(java.util.Comparator.comparingLong(value -> Math.abs((long) value - duration)))
                    .orElse(defaultDuration);
        }
    }
}
