package com.ai168.vedio.controller;

import com.ai168.vedio.dto.VideoModelConfigurationView;
import com.ai168.vedio.service.VideoModelCatalog;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 视频模型目录只公开能力和配置状态，密钥由后端使用。 */
@RestController
@RequestMapping("/api/video-models")
public class VideoModelController {
    private final VideoModelCatalog models;

    public VideoModelController(VideoModelCatalog models) {
        this.models = models;
    }

    @GetMapping
    public List<VideoModelConfigurationView> list() {
        return models.configurations();
    }
}
