package com.ai168.vedio.service;

import java.util.List;
import org.springframework.core.env.Environment;

/** 任务错误的统一脱敏与长度限制，不公开密钥、交付链接和本机路径。 */
public final class TaskErrorMessages {
    private static final List<String> KEY_PROPERTIES = List.of(
            "vedio.image-model.openai.api-key", "BANOPENAI_API_KEY",
            "vedio.image-model.relay.api-key",
            "vedio.image-model.api-token", "vedio.video-model.api-token",
            "vedio.video-model.runninghub.api-key", "RUNNINGHUB_API_KEY");

    private TaskErrorMessages() {
    }

    public static String sanitize(String value, Environment environment) {
        String[] secrets = KEY_PROPERTIES.stream()
                .map(name -> environment.getProperty(name, "").trim())
                .filter(secret -> !secret.isBlank())
                .toArray(String[]::new);
        return sanitize(value, secrets);
    }

    public static String sanitize(String value, String... secrets) {
        return sanitize(value, 240, secrets);
    }

    public static String sanitize(String value, int maximum, String... secrets) {
        if (value == null) {
            return null;
        }
        String safe = value;
        for (String secret : secrets) {
            if (secret != null && !secret.isBlank()) {
                safe = safe.replace(secret, "[密钥已隐藏]");
            }
        }
        safe = safe.replaceAll("(?i)https?://\\S+", "[链接已省略]")
                .replaceAll("(?i)Bearer\\s+\\S+", "Bearer [密钥已隐藏]")
                .replaceAll("\\bsk-[A-Za-z0-9_-]+", "[密钥已隐藏]")
                .replaceAll("(?i)[A-Z]:[\\\\/][^\\s\"'<>]+", "[本机路径已省略]")
                .replaceAll("[\\p{Cntrl}]", " ")
                .trim();
        int end = Math.min(safe.length(), maximum);
        if (end > 0 && end < safe.length() && Character.isHighSurrogate(safe.charAt(end - 1))) {
            end--;
        }
        return safe.substring(0, end);
    }
}
