package com.ai168.vedio.service;

import java.util.Set;
import java.util.regex.Pattern;

/** 图片渠道及模型约束，统一区分直接交付图片与异步预测任务。 */
public final class ImageProviders {
    public static final Set<String> SUPPORTED = Set.of("openai", "replicate", "relay");
    private static final Set<String> GPT_IMAGE_MODELS = Set.of("gpt-image-2", "gpt-image-2-2026-04-21");
    /** 中转站公开模型目录的别名，并保留原已支持的日期版本。 */
    private static final Set<String> RELAY_IMAGE_MODELS = Set.of(
            "gpt-image-2", "gpt-image-2-2026-04-21",
            "gpt-image-2.5-flare", "gpt-image-2.6-flare",
            "gpt-image-2.5-sunburst", "gpt-image-2.6-sunburst");
    private static final Pattern REPLICATE_MODEL = Pattern.compile(
            "[A-Za-z0-9][A-Za-z0-9._-]{0,63}/[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

    private ImageProviders() {
    }

    public static boolean isDirect(String provider) {
        return "openai".equals(provider) || "relay".equals(provider);
    }

    public static boolean validModel(String provider, String model) {
        if (model == null || model.length() > 128) {
            return false;
        }
        return switch (provider == null ? "" : provider) {
            case "openai" -> GPT_IMAGE_MODELS.contains(model);
            case "relay" -> RELAY_IMAGE_MODELS.contains(model);
            case "replicate" -> REPLICATE_MODEL.matcher(model).matches();
            default -> false;
        };
    }

    public static String label(String provider) {
        return switch (provider == null ? "" : provider) {
            case "openai" -> "OpenAI";
            case "relay" -> "中转站";
            case "replicate" -> "Replicate";
            default -> "图片服务";
        };
    }
}
