package com.ai168.vedio.service;

import com.ai168.vedio.entity.VideoTask;
import com.ai168.vedio.service.ReplicateVideoClient.ImageData;
import com.ai168.vedio.service.ReplicateVideoClient.Prediction;
import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/** RunningHub模型API：上传真实图片，按型号构造根JSON，统一查询视频结果。 */
@Component
public class RunningHubVideoClient {
    private static final Map<String, String> WAN_RESOLUTIONS = Map.of(
            "832x480", "832×480", "480x832", "480×832",
            "1280x720", "1280×720", "720x1280", "720×1280",
            "1920x1024", "1920×1024", "1024x1920", "1024×1920", "auto", "auto");
    private final String baseUrl;
    private final String apiKey;
    private final VideoModelCatalog models;
    private final RestClient restClient;

    public RunningHubVideoClient(Environment environment, VideoModelCatalog models) {
        baseUrl = environment.getProperty(VideoModelCatalog.RH_BASE_PROPERTY, VideoModelCatalog.RH_BASE_DEFAULT)
                .replaceAll("/+$", "");
        apiKey = VideoModelCatalog.runningHubKey(environment);
        this.models = models;
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(60));
        restClient = RestClient.builder().requestFactory(factory).build();
    }

    public String submit(VideoTask task, Map<String, ImageData> images) {
        requireConfiguration();
        VideoModelCatalog.Definition definition = models.definition(task.getModel());
        if (!"runninghub".equals(definition.provider())) {
            throw new VideoApiException("该视频模型不属于RunningHub", false);
        }
        String validation = models.parameterError(task.getModel(), parameters(task),
                new VideoModelCatalog.Inputs(images.containsKey("image"), images.containsKey("last_frame_image"),
                        images.containsKey("reference_images")));
        if (validation != null) {
            throw new VideoApiException(validation, false);
        }
        // 所有图片先检查，再上传；避免尾帧不合法时已创建收费任务。
        for (ImageData image : images.values()) {
            validateImage(image);
        }
        ImageData first = images.getOrDefault("image", images.get("reference_images"));
        String firstUrl = upload(first);
        String lastUrl = images.containsKey("last_frame_image") ? upload(images.get("last_frame_image")) : null;
        Map<String, Object> body = new LinkedHashMap<>();
        String endpoint;
        switch (task.getModel()) {
            case "rh-wan2.2" -> {
                endpoint = "/openapi/v2/rhart-video/wan-2.2/" + (lastUrl == null ? "image-to-video" : "start-to-end");
                body.put("imageUrl", firstUrl);
                body.put("prompt", task.getPrompt());
                body.put("duration", String.valueOf(task.getDurationSeconds()));
                body.put("resolution", WAN_RESOLUTIONS.get(task.getResolution()));
                if (lastUrl != null) {
                    body.put("lastImageUrl", lastUrl);
                }
            }
            case "rh-hailuo2.3-fast" -> {
                endpoint = "/openapi/v2/minimax/hailuo-2.3-fast/image-to-video";
                body.put("prompt", task.getPrompt());
                body.put("enablePromptExpansion", false);
                body.put("imageUrl", firstUrl);
                body.put("duration", String.valueOf(task.getDurationSeconds()));
            }
            case "rh-kling2.5-std", "rh-kling2.5-pro" -> {
                String tier = "rh-kling2.5-pro".equals(task.getModel()) ? "pro" : "std";
                endpoint = "/openapi/v2/kling-v2.5-turbo-" + tier + "/image-to-video";
                body.put("prompt", task.getPrompt());
                body.put("duration", String.valueOf(task.getDurationSeconds()));
                body.put("firstImageUrl", firstUrl);
                if (lastUrl != null) {
                    body.put("lastImageUrl", lastUrl);
                }
            }
            default -> throw new VideoApiException("未知RunningHub视频模型", false);
        }
        JsonNode response = postJson(endpoint, body, false);
        String id = response.path("taskId").asText("");
        if (!validTaskId(id)) {
            String error = businessError(response);
            throw new VideoApiException(error == null
                    ? "RunningHub提交未返回有效taskId，请先核对平台任务与账单，勿直接重复提交" : error, false);
        }
        return id;
    }

    private Map<String, Object> parameters(VideoTask task) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("prompt", task.getPrompt());
        parameters.put("durationSeconds", task.getDurationSeconds());
        parameters.put("resolution", task.getResolution());
        parameters.put("aspectRatio", task.getAspectRatio());
        parameters.put("generateAudio", task.getGenerateAudio());
        parameters.put("seed", task.getSeed());
        return parameters;
    }

    private void validateImage(ImageData image) {
        if (image == null || image.bytes() == null || image.bytes().length == 0
                || image.bytes().length > 1024 * 1024
                || !Set.of("image/png", "image/jpeg").contains(image.mimeType())) {
            throw new VideoApiException("RunningHub输入图片须为不超过1 MiB的PNG/JPEG，请先转换不支持的格式", false);
        }
    }

    private String upload(ImageData image) {
        validateImage(image);
        String filename = "image/png".equals(image.mimeType()) ? "reference.png" : "reference.jpg";
        ByteArrayResource resource = new ByteArrayResource(image.bytes()) {
            @Override
            public String getFilename() {
                return filename;
            }
        };
        HttpHeaders fileHeaders = new HttpHeaders();
        fileHeaders.setContentType(MediaType.parseMediaType(image.mimeType()));
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new HttpEntity<>(resource, fileHeaders));
        try {
            JsonNode response = restClient.post().uri(baseUrl + "/openapi/v2/media/upload/binary")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                    .contentType(MediaType.MULTIPART_FORM_DATA).body(body).retrieve().body(JsonNode.class);
            if (response == null || response.path("code").asInt(-1) != 0) {
                throw new VideoApiException("RunningHub图片上传失败："
                        + safeMessage(response == null ? "响应为空" : response.path("message").asText("未知错误")), false);
            }
            String url = response.path("data").path("download_url").asText("");
            if (!validMediaUrl(url)) {
                throw new VideoApiException("RunningHub上传响应缺少有效download_url，不能用fileName拼接外链", false);
            }
            return url;
        } catch (RestClientException exception) {
            throw new VideoApiException("RunningHub图片上传请求失败，未继续创建模型任务", false);
        }
    }

    public Prediction getPrediction(String taskId) {
        requireConfiguration();
        if (!validTaskId(taskId)) {
            throw new VideoApiException("RunningHub任务标识无效", false);
        }
        JsonNode response = postJson("/openapi/v2/query", Map.of("taskId", taskId), true);
        String status = response.path("status").asText("");
        String error = businessError(response);
        if ("FAILED".equals(status)) {
            return new Prediction("failed", null, error == null ? "RunningHub视频生成失败" : error);
        }
        if (error != null) {
            throw new VideoApiException(error, false);
        }
        return switch (status) {
            case "QUEUED" -> new Prediction("starting", null);
            case "RUNNING" -> new Prediction("processing", null);
            case "SUCCESS" -> new Prediction("succeeded", videoUrl(response));
            default -> throw new VideoApiException("RunningHub返回未知任务状态", false);
        };
    }

    private String videoUrl(JsonNode response) {
        for (JsonNode result : response.path("results")) {
            String url = result.path("url").asText("");
            String type = result.path("outputType").asText("").toLowerCase(java.util.Locale.ROOT);
            if (validMediaUrl(url) && ("mp4".equals(type) || "video/mp4".equals(type) || "video".equals(type)
                    || type.isBlank() && URI.create(url).getPath().toLowerCase(java.util.Locale.ROOT).endsWith(".mp4"))) {
                return url;
            }
        }
        throw new VideoApiException("RunningHub任务成功但结果中没有有效视频地址", false);
    }

    private JsonNode postJson(String path, Map<String, Object> body, boolean query) {
        try {
            JsonNode response = restClient.post().uri(baseUrl + path)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                    .contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(JsonNode.class);
            if (response == null) {
                throw new VideoApiException("RunningHub返回空响应，请核对平台任务记录", false);
            }
            return response;
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            throw new VideoApiException("RunningHub" + (query ? "查询" : "提交") + "返回HTTP " + status
                    + (query ? "，请核对API Key类型、权限或任务" : "，请先核对平台任务与账单再决定重试"),
                    query && (status == 429 || status >= 500));
        } catch (RestClientException exception) {
            throw new VideoApiException(query ? "RunningHub查询暂时失败，将继续受控轮询"
                    : "RunningHub提交结果不明确，请先核对平台任务与账单，勿直接重复提交", query);
        }
    }

    private String businessError(JsonNode response) {
        String code = response.path("errorCode").asText("");
        if (code.isBlank() || "0".equals(code)) {
            return null;
        }
        if ("1014".equals(code)) {
            return "RunningHub错误1014：接口仅支持企业级－共享API Key，请更换本机RunningHub密钥类型";
        }
        return safeMessage("RunningHub错误" + code + "："
                + response.path("errorMessage").asText("请核对模型参数、余额与企业级-共享API Key"));
    }

    private String safeMessage(String value) {
        return TaskErrorMessages.sanitize(value, 180, apiKey);
    }

    private boolean validTaskId(String value) {
        return value != null && value.matches("[A-Za-z0-9_-]{1,100}");
    }

    private boolean validMediaUrl(String value) {
        try {
            URI uri = URI.create(value);
            return "https".equals(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private void requireConfiguration() {
        String error = models.configurationError("rh-wan2.2");
        if (error != null) {
            throw new VideoApiException(error, false);
        }
    }
}
