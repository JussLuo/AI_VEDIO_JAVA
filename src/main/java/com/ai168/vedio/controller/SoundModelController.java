package com.ai168.vedio.controller;

import com.ai168.vedio.service.SoundVoiceCatalog;
import java.util.List;
import java.util.Map;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 公开声音模型可用状态，配置值仅用于判断而不返回密钥。 */
@RestController
public class SoundModelController {
    private final Environment environment;

    public SoundModelController(Environment environment) {
        this.environment = environment;
    }

    @GetMapping("/api/sound-models")
    public Map<String, Object> models() {
        boolean configured = !environment.getProperty("vedio.sound.api-key",
                environment.getProperty("vedio.video-model.runninghub.api-key", "")).isBlank();
        return Map.of("configured", configured,
                "configurationMessage", configured ? "" : "请在本机配置 RunningHub 密钥后生成声音",
                "voices", SoundVoiceCatalog.voices(),
                "models", List.of(
                        Map.of("type", "DIALOGUE", "model", "minimax-speech-2.8-hd", "label", "MiniMax Speech 2.8 HD"),
                        Map.of("type", "EFFECT", "model", "seed-audio-1.0", "label", "豆包 SeedAudio 1.0"),
                        Map.of("type", "MUSIC", "model", "minimax-music-2.6", "label", "MiniMax Music 2.6")));
    }
}
