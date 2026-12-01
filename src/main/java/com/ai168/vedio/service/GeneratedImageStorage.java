package com.ai168.vedio.service;

import com.ai168.vedio.entity.Asset;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** 只下载经过鉴权的 Replicate 交付原图，再提交为项目托管素材。 */
@Service
public class GeneratedImageStorage {
    private static final Logger LOGGER = LoggerFactory.getLogger(GeneratedImageStorage.class);
    private static final long MAX_IMAGE_SIZE = 20L * 1024 * 1024;
    private final ManagedImageAssetWriter assetWriter;
    private final HttpClient httpClient;
    private final Path temporaryDirectory;
    private final String apiToken;
    private final Duration downloadTimeout;

    @Autowired
    public GeneratedImageStorage(ManagedImageAssetWriter assetWriter, Environment environment) {
        this(assetWriter, environment, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build());
    }

    public GeneratedImageStorage(ManagedImageAssetWriter assetWriter, Environment environment, HttpClient httpClient) {
        if (httpClient.followRedirects() != HttpClient.Redirect.NEVER) {
            throw new IllegalArgumentException("生成图片下载客户端必须禁用跳转");
        }
        this.assetWriter = assetWriter;
        this.httpClient = httpClient;
        this.temporaryDirectory = Path.of(environment.getProperty("vedio.upload-dir", "./data/uploads"))
                .toAbsolutePath().normalize().resolve(".generated-tmp");
        String token = environment.getProperty("vedio.image-model.api-token");
        this.apiToken = token == null || token.isBlank()
                ? environment.getProperty("vedio.video-model.api-token", "").trim() : token.trim();
        long timeoutMillis = environment.getProperty("vedio.image-tasks.download-timeout-ms", Long.class, 300000L);
        if (timeoutMillis < 100 || timeoutMillis > 900000) {
            throw new IllegalArgumentException("图片下载截止时间须位于 100 至 900000 毫秒");
        }
        this.downloadTimeout = Duration.ofMillis(timeoutMillis);
    }

    public Asset save(String projectId, String shotId, String outputUrl) {
        URI uri = trustedDeliveryUri(outputUrl);
        assetWriter.validateTarget(projectId, shotId);
        if (apiToken.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Replicate 图片下载鉴权未配置");
        }
        Path temporary = null;
        try {
            Files.createDirectories(temporaryDirectory);
            temporary = Files.createTempFile(temporaryDirectory, "generated-", ".part");
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(downloadTimeout)
                    .header("Authorization", "Bearer " + apiToken)
                    .GET()
                    .build();
            try (ImageDownloadDeadline deadline = new ImageDownloadDeadline(downloadTimeout)) {
                HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
                try (InputStream input = response.body()) {
                    deadline.attach(input);
                    if (response.statusCode() != 200) {
                        throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "生成图片下载失败，交付跳转不会被跟随");
                    }
                    if (response.headers().firstValueAsLong("Content-Length").orElse(0) > MAX_IMAGE_SIZE) {
                        throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "生成图片超过 20 MiB");
                    }
                    downloadBounded(input, temporary, deadline);
                }
            }
            byte[] bytes = Files.readAllBytes(temporary);
            ImageContentValidator.DecodedImage decoded = ImageContentValidator.inspect(bytes, false);
            return assetWriter.save(projectId, shotId, new ManagedImageAssetWriter.NewImage(
                    temporary, null, decoded.mimeType(), "GENERATED_IMAGE", "生成图片"));
        } catch (HttpTimeoutException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "生成图片下载超时，响应等待已取消");
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "下载或保存生成图片失败");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "生成图片下载已中断");
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "生成图片内容无效或解码尺寸超出范围");
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException exception) {
                    LOGGER.error("生成图片临时文件清理失败，请检查托管目录");
                }
            }
        }
    }

    /** 将直接交付的图片字节保存为项目素材，沿用文件与事务补偿。 */
    public Asset saveBytes(String projectId, String shotId, byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_IMAGE_SIZE) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "生成图片必须位于 20 MiB 托管上限以内");
        }
        ImageContentValidator.DecodedImage decoded = ImageContentValidator.inspect(bytes, false);
        return assetWriter.save(projectId, shotId, new ManagedImageAssetWriter.NewImage(
                null, bytes, decoded.mimeType(), "GENERATED_IMAGE", "生成图片"));
    }

    private void downloadBounded(InputStream input, Path temporary, ImageDownloadDeadline deadline) throws IOException {
        try (OutputStream output = Files.newOutputStream(temporary)) {
            byte[] buffer = new byte[8192];
            long total = 0;
            while (true) {
                deadline.check();
                int count = input.read(buffer);
                if (count == -1) {
                    deadline.check();
                    return;
                }
                total += count;
                if (total > MAX_IMAGE_SIZE) {
                    throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "生成图片超过 20 MiB");
                }
                output.write(buffer, 0, count);
            }
        } catch (IOException exception) {
            deadline.check();
            throw exception;
        }
    }

    private URI trustedDeliveryUri(String outputUrl) {
        URI uri;
        try {
            uri = URI.create(outputUrl == null ? "" : outputUrl);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "生成图片交付地址无效");
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || !(host.equals("replicate.delivery") || host.endsWith(".replicate.delivery"))
                || uri.getUserInfo() != null || uri.getFragment() != null
                || uri.getPort() != -1 && uri.getPort() != 443) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "生成图片交付地址无效");
        }
        return uri;
    }
}
