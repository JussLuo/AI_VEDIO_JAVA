package com.ai168.vedio.service;

import com.ai168.vedio.entity.ImageTask;
import com.ai168.vedio.dto.ImageModelConfigurationView.SizeOption;
import com.ai168.vedio.service.ReplicateImageClient.ImageData;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.springframework.core.env.Environment;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** OpenAI兼容图片请求与校验，官方渠道保留BAN环境变量兼容。 */
@Component
public class OpenAiImageClient {
    private static final int MAX_IMAGE_BYTES = 20 * 1024 * 1024;
    static final long MAX_REFERENCE_TOTAL_BYTES = 50L * 1024 * 1024;
    private static final int MAX_BASE64_LENGTH = ((MAX_IMAGE_BYTES + 2) / 3) * 4;
    private static final int MAX_RESPONSE_BYTES = 32 * 1024 * 1024;
    private static final int MAX_ERROR_BYTES = 8192;
    private final String provider;
    private final String label;
    private final String propertyPrefix;
    private final String model;
    private final String baseUrl;
    private final String apiKey;
    private final String quality;
    private final long timeoutMillis;
    private final String proxyUrl;
    private final InetSocketAddress proxyAddress;
    private final OpenAiImageParameters parameters;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    @Autowired
    public OpenAiImageClient(Environment environment, OpenAiImageParameters parameters) {
        this(environment, parameters, "openai");
    }

    OpenAiImageClient(Environment environment, OpenAiImageParameters parameters, String provider) {
        if (!ImageProviders.isDirect(provider)) {
            throw new IllegalArgumentException("图片直接交付渠道无效");
        }
        this.provider = provider;
        this.label = ImageProviders.label(provider);
        this.propertyPrefix = "vedio.image-model." + provider + ".";
        this.parameters = parameters;
        this.model = property(environment, "model", "gpt-image-2");
        this.baseUrl = property(environment, "base-url",
                "openai".equals(provider) ? "https://api.openai.com/v1" : "").replaceAll("/+$", "");
        String configuredKey = property(environment, "api-key", "");
        this.apiKey = "openai".equals(provider) && configuredKey.isBlank()
                ? environment.getProperty("BANOPENAI_API_KEY", "").trim() : configuredKey;
        this.quality = property(environment, "quality", "medium");
        this.timeoutMillis = environment.getProperty(
                propertyPrefix + "request-timeout-ms", Long.class, 300000L);
        this.proxyUrl = property(environment, "proxy-url",
                "openai".equals(provider) ? environment.getProperty("BANOPENAI_PROXY_URL", "") : "");
        this.proxyAddress = resolveProxy(proxyUrl);
        HttpClient.Builder transport = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NEVER);
        if (proxyAddress != null) {
            transport.proxy(ProxySelector.of(proxyAddress));
        }
        this.httpClient = transport.build();
        this.objectMapper = new ObjectMapper(JsonFactory.builder()
                .streamReadConstraints(StreamReadConstraints.builder()
                        .maxStringLength(MAX_BASE64_LENGTH)
                        .maxNestingDepth(16)
                        .build())
                .build());
    }

    public String getModel() {
        return model;
    }

    public String getQuality() {
        return quality;
    }

    public Duration requestTimeout() {
        return Duration.ofMillis(timeoutMillis);
    }

    public boolean isConfigured() {
        return validModel(model) && !apiKey.isBlank() && apiKey.length() <= 2048
                && apiKey.chars().allMatch(character -> character >= 0x21 && character <= 0x7E)
                && parameters.validQuality(quality) && timeoutMillis >= 100 && timeoutMillis <= 900000
                && validBaseUrl() && (proxyUrl.isBlank() || proxyAddress != null);
    }

    public ImageGenerationClient.Submission submit(ImageTask task, List<ImageData> images) {
        if (!isConfigured()) {
            throw new ImageSubmissionRejectedException("本机 " + label + " 图片模型或代理配置无效");
        }
        SizeOption option = parameters.resolve(task.getResolution(), task.getAspectRatio());
        String size = task.getSize() == null ? option.size() : task.getSize();
        String requestedQuality = task.getQuality() == null ? quality : task.getQuality();
        if (!provider.equals(task.getProvider()) || !validModel(task.getModel())
                || task.getPrompt() == null || task.getPrompt().isBlank()
                || task.getPrompt().length() > 12000 || images == null || images.size() > 14
                || !OpenAiImageParameters.FORMATS.contains(task.getOutputFormat())
                || !parameters.validSize(size) || !parameters.validQuality(requestedQuality)) {
            throw new ImageSubmissionRejectedException(label + " 图片输入或尺寸不符合模型要求");
        }
        HttpRequest request;
        try {
            request = request(task, images, size, requestedQuality);
        } catch (IOException | IllegalArgumentException exception) {
            throw new ImageSubmissionRejectedException(label + " 图片参考素材或请求参数无效");
        }
        int responseStatus = 0;
        String requestId = null;
        try (ImageDownloadDeadline deadline = new ImageDownloadDeadline(requestTimeout())) {
            HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            responseStatus = response.statusCode();
            requestId = requestId(response);
            try (InputStream input = response.body()) {
                deadline.attach(input);
                if (responseStatus >= 400 && responseStatus < 500) {
                    throw new ImageSubmissionRejectedException(diagnostic(
                            label + " 图片请求被拒绝", responseStatus, requestId, errorSummary(input)));
                }
                if (responseStatus != 200) {
                    throw new ImageSubmissionUncertainException(diagnostic(
                            label + " 服务返回异常，提交结果需核对", responseStatus, requestId, errorSummary(input)));
                }
                if (response.headers().firstValueAsLong("Content-Length").orElse(0) > MAX_RESPONSE_BYTES) {
                    throw new ImageSubmissionUncertainException(diagnostic(
                            label + " 图片响应超出托管大小，提交结果需核对", responseStatus, requestId, null));
                }
                ImageGenerationClient.Submission result = decode(
                        readBounded(input, deadline), size, task.getOutputFormat(), deadline);
                deadline.check();
                return result;
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ImageSubmissionUncertainException(diagnostic(
                    label + " 图片请求已中断，提交结果需核对", responseStatus, requestId, null));
        } catch (HttpConnectTimeoutException exception) {
            throw new ImageSubmissionUncertainException(diagnostic(
                    label + " 连接超时，请核对网络或图片代理；提交结果需核对", responseStatus, requestId, null));
        } catch (HttpTimeoutException exception) {
            throw new ImageSubmissionUncertainException(diagnostic(
                    label + " 图片请求超时，提交结果需核对", responseStatus, requestId, null));
        } catch (ResponseStatusException exception) {
            throw new ImageSubmissionUncertainException(diagnostic(
                    label + " 图片读取或交付失败，提交结果需核对", responseStatus, requestId, exception.getReason()));
        } catch (IllegalArgumentException exception) {
            throw new ImageSubmissionUncertainException(diagnostic(
                    label + " 图片交付无效，提交结果需核对", responseStatus, requestId, exception.getMessage()));
        } catch (IOException exception) {
            throw new ImageSubmissionUncertainException(diagnostic(
                    label + " 连接或响应读取失败，提交结果需核对", responseStatus, requestId, null));
        }
    }

    private String diagnostic(String reason, int status, String requestId, String detail) {
        String metadata = status == 0 ? "" : "HTTP " + status;
        if (requestId != null) {
            metadata += (metadata.isEmpty() ? "" : "；") + "请求编号 " + requestId;
        }
        String message = reason + (metadata.isEmpty() ? "" : "（" + metadata + "）");
        if (detail != null && !detail.isBlank()) {
            message += "：" + detail;
        }
        return TaskErrorMessages.sanitize(message, apiKey);
    }

    private String requestId(HttpResponse<?> response) {
        String value = response.headers().firstValue("x-request-id")
                .or(() -> response.headers().firstValue("request-id"))
                .orElse(null);
        return value != null && value.matches("[A-Za-z0-9][A-Za-z0-9_.:-]{0,99}") ? value : null;
    }

    private String errorSummary(InputStream input) {
        try {
            JsonNode root = objectMapper.readTree(input.readNBytes(MAX_ERROR_BYTES));
            JsonNode error = root == null ? null : root.get("error");
            if (error == null || !error.isObject()) {
                return null;
            }
            String message = error.path("message").isTextual() ? error.path("message").asText() : "";
            String code = error.path("code").isTextual() ? error.path("code").asText() : "";
            return TaskErrorMessages.sanitize((code.isBlank() ? "" : code + "；") + message, apiKey);
        } catch (IOException | RuntimeException exception) {
            return null;
        }
    }

    private static InetSocketAddress resolveProxy(String value) {
        if (value.isBlank() || value.length() > 2048) {
            return null;
        }
        try {
            URI uri = URI.create(value);
            int port = uri.getPort() == -1 ? 80 : uri.getPort();
            if (!"http".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                    || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                    || !(uri.getPath().isEmpty() || "/".equals(uri.getPath())) || port < 1 || port > 65535) {
                return null;
            }
            return InetSocketAddress.createUnresolved(uri.getHost(), port);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private HttpRequest request(
            ImageTask task,
            List<ImageData> images,
            String size,
            String quality)
            throws IOException {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("model", task.getModel());
        fields.put("prompt", task.getPrompt());
        fields.put("n", "1");
        fields.put("size", size);
        fields.put("quality", quality);
        fields.put("output_format", "jpg".equals(task.getOutputFormat()) ? "jpeg" : "png");
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .timeout(requestTimeout())
                .header("Authorization", "Bearer " + apiKey);
        if (images.isEmpty()) {
            Map<String, Object> json = new LinkedHashMap<>(fields);
            json.put("n", 1);
            return builder.uri(URI.create(baseUrl + "/images/generations"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(objectMapper.writeValueAsBytes(json)))
                    .build();
        }
        String boundary = "image-" + UUID.randomUUID();
        return builder.uri(URI.create(baseUrl + "/images/edits"))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(multipart(fields, images, boundary))
                .build();
    }

    private HttpRequest.BodyPublisher multipart(Map<String, String> fields, List<ImageData> images, String boundary)
            throws IOException {
        List<HttpRequest.BodyPublisher> parts = new ArrayList<>();
        for (Map.Entry<String, String> field : fields.entrySet()) {
            parts.add(textPart("--" + boundary + "\r\nContent-Disposition: form-data; name=\""
                    + field.getKey() + "\"\r\n\r\n" + field.getValue() + "\r\n"));
        }
        int index = 0;
        long total = 0;
        for (ImageData image : images) {
            total += image.byteSize();
            if (image.byteSize() == 0 || image.byteSize() > MAX_IMAGE_BYTES || total > MAX_REFERENCE_TOTAL_BYTES) {
                throw new IllegalArgumentException("图片参考素材超出单图 20 MiB 或总计 50 MiB 上限");
            }
            byte[] bytes = image.bytes();
            String actualType = ImageContentValidator.inspect(bytes, false).mimeType();
            if (!actualType.equals(image.mimeType())) {
                throw new IllegalArgumentException("图片参考格式与内容不符");
            }
            String extension = "image/png".equals(actualType) ? "png" : "jpg";
            parts.add(textPart("--" + boundary + "\r\nContent-Disposition: form-data; name=\"image[]\"; filename=\""
                    + "reference-" + ++index + "." + extension + "\"\r\nContent-Type: " + actualType + "\r\n\r\n"));
            parts.add(HttpRequest.BodyPublishers.ofByteArray(bytes));
            parts.add(textPart("\r\n"));
        }
        parts.add(textPart("--" + boundary + "--\r\n"));
        return HttpRequest.BodyPublishers.concat(parts.toArray(HttpRequest.BodyPublisher[]::new));
    }

    private HttpRequest.BodyPublisher textPart(String value) {
        return HttpRequest.BodyPublishers.ofByteArray(value.getBytes(StandardCharsets.UTF_8));
    }

    private byte[] readBounded(InputStream input, ImageDownloadDeadline deadline) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        while (true) {
            deadline.check();
            int count = input.read(buffer);
            if (count == -1) {
                deadline.check();
                return output.toByteArray();
            }
            total += count;
            if (total > MAX_RESPONSE_BYTES) {
                throw new IllegalArgumentException(label + " 图片响应超出读取上限");
            }
            output.write(buffer, 0, count);
        }
    }

    private ImageGenerationClient.Submission decode(
            byte[] body,
            String size,
            String format,
            ImageDownloadDeadline deadline) throws IOException {
        deadline.check();
        JsonNode response = objectMapper.readTree(body);
        deadline.check();
        JsonNode data = response == null ? null : response.get("data");
        if (data == null || !data.isArray() || data.size() != 1 || !data.get(0).path("b64_json").isTextual()) {
            throw new IllegalArgumentException(label + " 图片响应未交付单张图片");
        }
        String encoded = data.get(0).path("b64_json").asText();
        if (encoded.isBlank() || encoded.length() > MAX_BASE64_LENGTH) {
            throw new IllegalArgumentException(label + " 图片编码超出允许范围");
        }
        byte[] bytes = Base64.getDecoder().decode(encoded);
        deadline.check();
        if (bytes.length == 0 || bytes.length > MAX_IMAGE_BYTES) {
            throw new IllegalArgumentException(label + " 图片超过 20 MiB 托管上限");
        }
        validateDimensions(bytes, size);
        deadline.check();
        String mimeType = ImageContentValidator.inspect(bytes, false).mimeType();
        deadline.check();
        String expectedType = "png".equals(format) ? "image/png" : "image/jpeg";
        if (!expectedType.equals(mimeType)) {
            throw new IllegalArgumentException(label + " 图片格式与请求不符");
        }
        return new ImageGenerationClient.Submission(null, bytes, mimeType);
    }

    private void validateDimensions(byte[] bytes, String size) throws IOException {
        String[] requested = size.split("x");
        int width = Integer.parseInt(requested[0]);
        int height = Integer.parseInt(requested[1]);
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new IllegalArgumentException(label + " 图片无法解码");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                if (reader.getWidth(0) != width || reader.getHeight(0) != height) {
                    throw new IllegalArgumentException(label + " 图片尺寸与请求不符");
                }
            } finally {
                reader.dispose();
            }
        }
    }

    @PreDestroy
    public void close() {
        httpClient.shutdownNow();
    }

    private boolean validBaseUrl() {
        try {
            URI uri = URI.create(baseUrl);
            return ("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()))
                    && uri.getHost() != null && uri.getUserInfo() == null
                    && uri.getQuery() == null && uri.getFragment() == null;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private boolean validModel(String value) {
        return ImageProviders.validModel(provider, value);
    }

    private String property(Environment environment, String name, String fallback) {
        return environment.getProperty(propertyPrefix + name, fallback).trim();
    }
}
