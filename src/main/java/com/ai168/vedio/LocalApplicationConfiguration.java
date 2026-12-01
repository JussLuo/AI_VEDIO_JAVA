package com.ai168.vedio;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.springframework.core.env.PropertyResolver;

/** 从程序所在模块定位本机配置，使 IDEA 上层工作目录也能正确加载。 */
public final class LocalApplicationConfiguration {
    private LocalApplicationConfiguration() {
    }

    public static Map<String, Object> defaults(Path applicationDirectory, PropertyResolver configuration) {
        if (configuration.containsProperty("spring.config.location")
                || configuration.containsProperty("spring.config.additional-location")) {
            return Map.of();
        }
        return defaults(applicationDirectory);
    }

    public static Map<String, Object> defaults(Path applicationDirectory) {
        if (applicationDirectory == null) {
            return Map.of();
        }
        Path directory = applicationDirectory.toAbsolutePath().normalize();
        for (int level = 0; level < 4 && directory != null; level++) {
            Path configuration = directory.resolve("config/application-local.yml");
            if (Files.isRegularFile(configuration)) {
                return Map.of("spring.config.additional-location", "optional:" + configuration.toUri());
            }
            directory = directory.getParent();
        }
        return Map.of();
    }
}
