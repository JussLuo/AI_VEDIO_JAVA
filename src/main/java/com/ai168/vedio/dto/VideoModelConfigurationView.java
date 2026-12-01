package com.ai168.vedio.dto;

import java.util.List;

/** 可公开的视频模型能力与配置状态，不包含密钥。 */
public record VideoModelConfigurationView(
        String model,
        String label,
        String provider,
        boolean configured,
        String configurationMessage,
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
}
