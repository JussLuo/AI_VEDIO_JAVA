package com.ai168.vedio.controller;

import com.ai168.vedio.dto.ImageModelConfigurationView;
import com.ai168.vedio.service.ImageGenerationClient;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 只读图片模型能力，供画布显示本机配置状态和实际生成尺寸。 */
@RestController
@RequestMapping("/api/image-models")
public class ImageModelController {
    private final ImageGenerationClient client;

    public ImageModelController(ImageGenerationClient client) {
        this.client = client;
    }

    @GetMapping
    public List<ImageModelConfigurationView> list() {
        return client.configurations();
    }

    @GetMapping("/current")
    public ImageModelConfigurationView current() {
        return client.configuration();
    }
}
