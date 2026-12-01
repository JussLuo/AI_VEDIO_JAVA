package com.ai168.vedio.service;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/** RunningHub 声音模型适配入口。 */
@Component
public class RunningHubSoundClient implements SoundGenerationClient {
    private static final Set<String> EMOTIONS = Set.of(
            "happy", "sad", "angry", "fearful", "disgusted", "surprised", "neutral");
    private final String baseUrl;
    private final String apiKey;
    private final RestClient client;

    public RunningHubSoundClient(Environment environment) {
        baseUrl = environment.getProperty(VideoModelCatalog.RH_BASE_PROPERTY, VideoModelCatalog.RH_BASE_DEFAULT)
                .replaceAll("/+$", "");
        apiKey = environment.getProperty("vedio.sound.api-key", VideoModelCatalog.runningHubKey(environment)).trim();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15)).build());
        factory.setReadTimeout(Duration.ofSeconds(60));
        client = RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public String submit(Request request) {
        validate(request);
        Map<String, Object> body = new LinkedHashMap<>();
        String endpoint;
        switch (request.type()) {
            case "DIALOGUE" -> {
                endpoint = "/openapi/v2/rhart-audio/text-to-audio/speech-2.8-hd";
                body.put("text", request.text());
                body.put("voice_id", request.voiceId());
                body.put("speed", request.speed());
                body.put("volume", 1);
                body.put("pitch", 0);
                body.put("emotion", request.emotion());
                body.put("enable_base64_output", false);
                body.put("english_normalization", false);
            }
            case "EFFECT" -> {
                endpoint = "/openapi/v2/bytedance/doubao-seed-audio-1.0";
                body.put("text_prompt", "生成 " + request.durationSeconds()
                        + " 秒独立环境音效，只包含以下声音，无人声、对白、旁白或背景音乐：\n" + request.text());
                body.put("format", "wav");
                body.put("sample_rate", "44100");
                body.put("speech_rate", 0);
                body.put("loudness_rate", 0);
                body.put("pitch_rate", 0);
            }
            default -> {
                endpoint = "/openapi/v2/minimax/music-2.6/text-to-instrumental";
                body.put("prompt", request.text());
                body.put("format", "wav");
                body.put("sampleRate", "44100");
                body.put("bitrate", "256000");
            }
        }
        JsonNode response = post(endpoint, body, false);
        String id = response.path("taskId").asText("");
        if (!id.matches("[A-Za-z0-9_-]{1,80}")) {
            if (concurrencyLimited(response)) {
                throw new SoundApiException("供应商并发额度已满，等待排队重试", true, false, true);
            }
            String code = safeCode(response);
            if (!code.isBlank() && !"0".equals(code)) {
                throw new SoundApiException("RunningHub 声音提交被拒绝（代码 " + code + "）", false, false);
            }
            throw new SoundApiException("声音提交未返回任务标识，请核对平台任务和账单后处理", false, true);
        }
        return id;
    }

    @Override
    public Prediction query(String taskId) {
        if (taskId == null || !taskId.matches("[A-Za-z0-9_-]{1,80}")) {
            throw new SoundApiException("无效声音任务标识", false, false);
        }
        JsonNode response = post("/openapi/v2/query", Map.of("taskId", taskId), true);
        String status = response.path("status").asText("").toUpperCase(Locale.ROOT);
        if ("FAILED".equals(status)) {
            if (concurrencyLimited(response)) {
                return new Prediction("FAILED", null, "供应商并发额度已满，等待排队重试", true);
            }
            String code = safeCode(response);
            return new Prediction("FAILED", null,
                    "RunningHub 声音任务失败" + (code.isBlank() ? "" : "（代码 " + code + "）"));
        }
        if ("SUCCESS".equals(status) || "SUCCEEDED".equals(status)) {
            for (JsonNode result : response.path("results")) {
                String url = result.path("url").asText("");
                if (!url.isBlank() && audioResult(result, url)) {
                    return new Prediction("SUCCEEDED", url, null);
                }
            }
            throw new SoundApiException("声音任务尚未返回有效音频结果，将继续受控查询", true, false);
        }
        if (List.of("QUEUED", "RUNNING", "PENDING").contains(status)) {
            return new Prediction("RUNNING", null, null);
        }
        throw new SoundApiException("RunningHub 声音任务状态暂时不可用，将继续受控查询", true, false);
    }

    private void validate(Request request) {
        if (request == null || request.type() == null || request.text() == null || request.text().isBlank()
                || !Set.of("DIALOGUE", "EFFECT", "MUSIC").contains(request.type())
                || !Double.isFinite(request.durationSeconds()) || request.durationSeconds() <= 0
                || request.durationSeconds() > 86400) {
            throw new SoundApiException("声音生成类型、文字或时长无效", false, false);
        }
        int limit = "EFFECT".equals(request.type()) ? 2800 : "MUSIC".equals(request.type()) ? 2000 : 4000;
        if (request.text().length() > limit) {
            throw new SoundApiException("声音生成文字超过 " + limit + " 字符", false, false);
        }
        if ("DIALOGUE".equals(request.type()) && (!SoundVoiceCatalog.voiceIds().contains(request.voiceId())
                || !Double.isFinite(request.speed()) || request.speed() < 0.5 || request.speed() > 2
                || !EMOTIONS.contains(request.emotion()))) {
            throw new SoundApiException("角色声线、语速或情绪无效", false, false);
        }
    }

    private JsonNode post(String endpoint, Map<String, Object> body, boolean query) {
        if (apiKey.isBlank()) {
            throw new SoundApiException("RunningHub 尚未配置企业级共享 API Key", false, false);
        }
        try {
            URI base = URI.create(baseUrl);
            if (!Set.of("https", "http").contains(base.getScheme()) || base.getHost() == null
                    || base.getUserInfo() != null || base.getQuery() != null || base.getFragment() != null
                    || !base.getPath().isEmpty()) {
                throw new SoundApiException("RunningHub 基础地址无效", false, false);
            }
            JsonNode result = client.post().uri(baseUrl + endpoint)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                    .contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(JsonNode.class);
            if (result == null || !result.isObject()) {
                throw new SoundApiException("RunningHub 声音响应无效，请先核对原任务", query, !query);
            }
            return result;
        } catch (RestClientResponseException exception) {
            int status = exception.getStatusCode().value();
            if (!query && status == 429) {
                try {
                    JsonNode rejected = new com.fasterxml.jackson.databind.ObjectMapper()
                            .readTree(exception.getResponseBodyAsString());
                    if (rejected != null && rejected.path("taskId").asText("").matches("[A-Za-z0-9_-]{1,80}")) {
                        // 有有效任务标识时可能已经创建任务，保留标识查询，禁止按拒绝自动重发。
                        return rejected;
                    }
                    if (concurrencyLimited(rejected)) {
                        throw new SoundApiException("供应商并发额度已满，等待排队重试", true, false, true);
                    }
                } catch (com.fasterxml.jackson.core.JsonProcessingException ignored) {
                    // 未明确说明并发拒绝时不推断可安全重发。
                }
            }
            boolean temporary = status == 429 || status >= 500;
            throw new SoundApiException("RunningHub 声音接口返回 HTTP " + status,
                    query && temporary, !query && status >= 500);
        } catch (RestClientException exception) {
            throw new SoundApiException(query ? "声音查询暂时失败，将继续受控查询"
                    : "声音提交结果不明确，请核对原任务和账单", query, !query);
        } catch (IllegalArgumentException exception) {
            throw new SoundApiException("RunningHub 声音接口地址无效", false, false);
        }
    }

    private boolean audioResult(JsonNode result, String url) {
        String type = result.path("outputType").asText("").toLowerCase(Locale.ROOT);
        if (Set.of("audio", "wav", "mp3", "flac", "ogg", "m4a", "audio/wav", "audio/mpeg").contains(type)) {
            return true;
        }
        try {
            String path = URI.create(url).getPath().toLowerCase(Locale.ROOT);
            return path.matches(".*\\.(wav|mp3|flac|ogg|m4a)$");
        } catch (IllegalArgumentException | NullPointerException exception) {
            return false;
        }
    }

    private String safeCode(JsonNode response) {
        String code = response.path("errorCode").asText("");
        return code.matches("[0-9]{1,8}") ? code : "";
    }

    private boolean concurrencyLimited(JsonNode response) {
        if (response == null || !response.isObject()) {
            return false;
        }
        for (String field : List.of("errorMessage", "failedReason", "message", "msg", "errorMsg")) {
            String text = response.path(field).asText("").toLowerCase(Locale.ROOT);
            if (text.contains("quota exceeded for types: concurrency")) {
                return true;
            }
        }
        return false;
    }
}
