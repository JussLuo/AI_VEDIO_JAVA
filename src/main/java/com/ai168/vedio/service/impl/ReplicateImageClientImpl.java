package com.ai168.vedio.service.impl;

import com.ai168.vedio.entity.ImageTask;
import com.ai168.vedio.service.ImageSubmissionRejectedException;
import com.ai168.vedio.service.ImageSubmissionUncertainException;
import com.ai168.vedio.service.ReplicateImageClient;
import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

/** 使用官方模型预测路径，所有上游失败均转换为不含密钥的中文信息。 */
@Component
public class ReplicateImageClientImpl implements ReplicateImageClient {
    private static final String MODEL_PATTERN =
            "[A-Za-z0-9][A-Za-z0-9._-]{0,63}/[A-Za-z0-9][A-Za-z0-9._-]{0,63}";
    private final String baseUrl;
    private final String apiToken;
    private final String model;
    private final RestClient restClient;

    @Autowired
    public ReplicateImageClientImpl(Environment environment) {
        this(
                setting(environment, "base-url", "https://api.replicate.com/v1"),
                setting(environment, "api-token", ""),
                environment.getProperty("vedio.image-model.model", "google/nano-banana-pro"));
    }

    public ReplicateImageClientImpl(String baseUrl, String apiToken, String model) {
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
        this.apiToken = apiToken == null ? "" : apiToken.trim();
        this.model = model == null ? "" : model.trim();
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(60));
        this.restClient = RestClient.builder().requestFactory(requestFactory).build();
    }

    @Override
    public String getModel() {
        if (!validModel(model)) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "图片模型名称须为拥有者与模型名");
        }
        return model;
    }

    @Override
    public boolean isConfigured() {
        return !apiToken.isBlank() && apiToken.length() <= 2048
                && apiToken.chars().allMatch(character -> character >= 0x21 && character <= 0x7E)
                && validBaseUrl() && validModel(model);
    }

    @Override
    public String submit(ImageTask task, List<ImageData> images) {
        requireConfiguration();
        if (!validModel(task.getModel()) || images.size() > 14) {
            throw new ImageSubmissionRejectedException("图片模型名称或参考图数量无效");
        }
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("prompt", task.getPrompt());
        input.put("resolution", task.getResolution());
        input.put("aspect_ratio", task.getAspectRatio());
        input.put("output_format", task.getOutputFormat());
        input.put("image_input", images.stream().map(image -> "data:" + image.mimeType() + ";base64,"
                + Base64.getEncoder().encodeToString(image.bytes())).toList());
        try {
            JsonNode response = restClient.post()
                    .uri(baseUrl + "/models/" + task.getModel() + "/predictions")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("input", input))
                    .retrieve()
                    .onStatus(status -> !status.is2xxSuccessful(), (request, upstream) -> {
                        if (upstream.getStatusCode().is4xxClientError()) {
                            throw new ImageSubmissionRejectedException("Replicate 明确拒绝图片任务，请检查配置与输入");
                        }
                        throw new ImageSubmissionUncertainException("图片任务提交结果不明确，请人工核对 Replicate 任务");
                    })
                    .body(JsonNode.class);
            String id = response != null && response.path("id").isTextual() ? response.path("id").asText() : "";
            if (!id.matches("[A-Za-z0-9]{1,100}")) {
                throw new ImageSubmissionUncertainException("图片任务提交结果不明确，未取得有效预测标识，请人工核对");
            }
            return id;
        } catch (RestClientException exception) {
            throw new ImageSubmissionUncertainException("图片任务提交结果不明确，请人工核对 Replicate 任务");
        }
    }

    @Override
    public Prediction getPrediction(String predictionId) {
        requireConfiguration();
        if (predictionId == null || !predictionId.matches("[A-Za-z0-9]{1,100}")) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "图片预测任务标识无效");
        }
        try {
            JsonNode response = restClient.get()
                    .uri(baseUrl + "/predictions/" + predictionId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiToken)
                    .retrieve()
                    .onStatus(status -> !status.is2xxSuccessful(), (request, upstream) -> {
                        throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "查询图片预测任务暂时失败");
                    })
                    .body(JsonNode.class);
            if (response == null || !response.path("status").isTextual()) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "图片预测响应暂时无效");
            }
            String output = response.path("output").isTextual() ? response.path("output").asText() : null;
            return new Prediction(response.path("status").asText(), output);
        } catch (RestClientException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "查询图片预测任务暂时失败");
        }
    }

    private void requireConfiguration() {
        if (!isConfigured()) {
            throw new ImageSubmissionRejectedException("Replicate 图片模型未配置或配置无效");
        }
    }

    private boolean validBaseUrl() {
        try {
            URI uri = URI.create(baseUrl);
            return ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))
                    && uri.getHost() != null && uri.getUserInfo() == null;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static boolean validModel(String model) {
        return model != null && model.length() <= 128 && model.matches(MODEL_PATTERN);
    }

    private static String setting(Environment environment, String name, String defaultValue) {
        String value = environment.getProperty("vedio.image-model." + name);
        if (value == null || value.isBlank()) {
            value = environment.getProperty("vedio.video-model." + name, defaultValue);
        }
        return value;
    }
}
