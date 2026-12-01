package com.ai168.vedio.service.impl;

import com.ai168.vedio.entity.VideoTask;
import com.ai168.vedio.service.ReplicateVideoClient;
import com.fasterxml.jackson.databind.JsonNode;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

@Component
public class ReplicateVideoClientImpl implements ReplicateVideoClient {
    private final String baseUrl;
    private final String apiToken;
    private final RestClient restClient;

    public ReplicateVideoClientImpl(
            @Value("${vedio.video-model.base-url:https://api.replicate.com/v1}") String baseUrl,
            @Value("${vedio.video-model.api-token:}") String apiToken) {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.apiToken = apiToken;
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(60));
        this.restClient = RestClient.builder().requestFactory(requestFactory).build();
    }

    @Override
    public String submit(VideoTask task, Map<String, ImageData> images) {
        requireConfiguration();
        Map<String, Object> input = new HashMap<>();
        input.put("prompt", task.getPrompt());
        input.put("duration", task.getDurationSeconds());
        input.put("resolution", task.getResolution());
        input.put("aspect_ratio", task.getAspectRatio());
        input.put("generate_audio", task.getGenerateAudio());
        if ("seedance-2.5".equals(task.getModel())) {
            input.put("output_format", "mp4");
        }
        if (task.getSeed() != null) {
            input.put("seed", task.getSeed());
        }
        for (Map.Entry<String, ImageData> entry : images.entrySet()) {
            String dataUri = "data:" + entry.getValue().mimeType() + ";base64,"
                    + Base64.getEncoder().encodeToString(entry.getValue().bytes());
            input.put(entry.getKey(), "reference_images".equals(entry.getKey()) ? List.of(dataUri) : dataUri);
        }
        try {
            JsonNode response = restClient.post()
                    .uri(baseUrl + "/models/bytedance/" + task.getModel() + "/predictions")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("input", input))
                    .retrieve()
                    .body(JsonNode.class);
            String id = response == null ? "" : response.path("id").asText("");
            if (!id.matches("[a-zA-Z0-9]+")) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Replicate 未返回有效任务标识");
            }
            return id;
        } catch (RestClientException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Replicate 创建任务失败");
        }
    }

    @Override
    public Prediction getPrediction(String predictionId) {
        requireConfiguration();
        if (!predictionId.matches("[a-zA-Z0-9]+")) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "无效任务标识");
        }
        try {
            JsonNode response = restClient.get()
                    .uri(baseUrl + "/predictions/" + predictionId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiToken)
                    .retrieve()
                    .body(JsonNode.class);
            if (response == null) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Replicate 响应为空");
            }
            String status = response.path("status").asText("");
            String outputUrl = response.path("output").asText(null);
            return new Prediction(status, outputUrl);
        } catch (RestClientException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "查询 Replicate 任务失败");
        }
    }

    private void requireConfiguration() {
        if (baseUrl.isBlank() || apiToken.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Replicate 未配置");
        }
    }
}
