package com.ai168.vedio.controller;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

/** 声音接口中文错误响应。 */
@RestControllerAdvice(assignableTypes = {SoundController.class, SoundModelController.class})
public class SoundExceptionHandler {
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> json(HttpMessageNotReadableException exception) {
        return ResponseEntity.badRequest().body(Map.of("message", "声音请求 JSON 格式或字段类型无效"));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> status(ResponseStatusException exception) {
        return ResponseEntity.status(exception.getStatusCode())
                .body(Map.of("message", exception.getReason() == null ? "声音请求失败" : exception.getReason()));
    }
}
