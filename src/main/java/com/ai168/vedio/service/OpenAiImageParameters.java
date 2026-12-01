package com.ai168.vedio.service;

import com.ai168.vedio.dto.ImageModelConfigurationView.SizeOption;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/** 将工作台尺寸选项转换为 GPT-Image-2 的明确像素尺寸。 */
@Component
public class OpenAiImageParameters {
    public static final List<String> RESOLUTIONS = List.of("1K", "2K", "4K");
    public static final List<String> RATIOS = List.of(
            "match_input_image", "1:1", "2:3", "3:2", "3:4", "4:3",
            "4:5", "5:4", "9:16", "16:9", "21:9");
    public static final List<String> FORMATS = List.of("jpg", "png");
    private static final Set<String> QUALITIES = Set.of("low", "medium", "high", "auto");

    public SizeOption resolve(String resolution, String ratio) {
        if (!RESOLUTIONS.contains(resolution) || !RATIOS.contains(ratio)) {
            return new SizeOption(resolution, ratio, null, "图片分辨率或画幅不支持");
        }
        if ("match_input_image".equals(ratio)) {
            return new SizeOption(resolution, ratio, null, "GPT-Image-2 图片请选择明确画幅，以便预览实际尺寸");
        }
        String[] parts = ratio.split(":");
        int ratioWidth = Integer.parseInt(parts[0]);
        int ratioHeight = Integer.parseInt(parts[1]);
        int edge = switch (resolution) {
            case "1K" -> ratioWidth == ratioHeight ? 1024 : 1536;
            case "2K" -> 2048;
            default -> 3840;
        };
        int width = ratioWidth >= ratioHeight ? edge : roundEdge(edge * (double) ratioWidth / ratioHeight);
        int height = ratioHeight >= ratioWidth ? edge : roundEdge(edge * (double) ratioHeight / ratioWidth);
        String size = width + "x" + height;
        String reason = validSize(size) ? null : "请求尺寸超过 GPT-Image-2 的像素或边长限制，请调整分辨率";
        return new SizeOption(resolution, ratio, size, reason);
    }

    public boolean validSize(String size) {
        if (size == null || !size.matches("[1-9][0-9]{1,3}x[1-9][0-9]{1,3}")) {
            return false;
        }
        String[] parts = size.split("x");
        int width = Integer.parseInt(parts[0]);
        int height = Integer.parseInt(parts[1]);
        long pixels = (long) width * height;
        return width % 16 == 0 && height % 16 == 0
                && Math.max(width, height) <= 3840
                && Math.max(width, height) <= 3L * Math.min(width, height)
                && pixels >= 655360 && pixels <= 8294400;
    }

    public boolean validQuality(String quality) {
        return quality != null && QUALITIES.contains(quality);
    }

    private int roundEdge(double value) {
        return (int) Math.round(value / 16) * 16;
    }
}
