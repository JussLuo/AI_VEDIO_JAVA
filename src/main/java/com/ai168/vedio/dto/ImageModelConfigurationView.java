package com.ai168.vedio.dto;

import java.util.List;

/** 当前图片模型的安全配置状态与尺寸能力，不包含鉴权信息。 */
public record ImageModelConfigurationView(
        String provider,
        String model,
        boolean configured,
        String configurationMessage,
        String quality,
        List<String> resolutions,
        List<String> aspectRatios,
        List<String> outputFormats,
        List<SizeOption> sizes) {

    /** 一组输入分辨率与画幅对应的确定尺寸及阻断原因。 */
    public record SizeOption(
            String resolution,
            String aspectRatio,
            String size,
            String blockedReason) {
    }
}
