package com.ai168.vedio.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** 声音请求采用精确 JSON 类型，避免数值、布尔与文本自动互转。 */
@Component
public class SoundJson {
    private static final Set<String> INTEGERS = Set.of("revision", "workflowRevision", "expectedRevision", "shotNumber");
    private static final Set<String> NUMBERS = Set.of(
            "speed", "startSeconds", "endSeconds", "durationSeconds", "effectsVolume", "musicVolume");
    private static final Set<String> TEXTS = Set.of(
            "key", "name", "voiceId", "roleKey", "text", "sourceLineKey", "emotion",
            "videoNodeKey", "videoTaskId", "workflowId", "musicPrompt", "effectsPrompt", "requestId");
    private final ObjectMapper json;

    public SoundJson(ObjectMapper json) {
        this.json = json.copy().configure(
                com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
    }

    public String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("声音快照保存失败", exception);
        }
    }

    public <T> T read(String value, Class<T> type) {
        try {
            return json.readValue(value, type);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("声音快照读取失败", exception);
        }
    }

    public <T> T request(JsonNode value, Class<T> type) {
        validateTypes(value);
        try {
            return json.treeToValue(value, type);
        } catch (JsonProcessingException exception) {
            throw bad("声音请求字段格式无效");
        }
    }

    private void validateTypes(JsonNode value) {
        if (value == null || value.isNull()) {
            throw bad("声音请求不能为 null");
        }
        if (value.isArray()) {
            value.forEach(this::validateTypes);
        } else if (value.isObject()) {
            value.fields().forEachRemaining(field -> {
                String key = field.getKey();
                JsonNode item = field.getValue();
                if ((key.equals("videoNodeKeys") || key.equals("issues")) && !item.isNull()) {
                    if (!item.isArray()) {
                        throw bad("声音请求字段必须为文本数组：" + key);
                    }
                    item.forEach(element -> {
                        if (!element.isTextual()) {
                            throw bad("声音请求字段必须为文本数组：" + key);
                        }
                    });
                }
                if (!item.isNull() && (INTEGERS.contains(key) && !item.isIntegralNumber()
                        || NUMBERS.contains(key) && !item.isNumber()
                        || TEXTS.contains(key) && !item.isTextual()
                        || key.equals("telephone") && !item.isBoolean())) {
                    throw bad("声音请求字段类型无效：" + key);
                }
                if (item.isContainerNode()) {
                    validateTypes(item);
                }
            });
        }
    }

    private ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
