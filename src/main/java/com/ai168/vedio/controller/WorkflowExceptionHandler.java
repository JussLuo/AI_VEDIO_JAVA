package com.ai168.vedio.controller;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

/** 仅为工作流和图片任务接口提供中文错误响应。 */
@RestControllerAdvice(assignableTypes = {
        WorkflowController.class,
        ImageTaskController.class,
        WorkflowExecutionController.class
})
public class WorkflowExceptionHandler {
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> handleJson(HttpMessageNotReadableException exception, HttpServletRequest request) {
        String resource = request.getRequestURI().contains("/image-tasks") ? "图片任务" : "工作流";
        return ResponseEntity.badRequest().body(Map.of("message", resource + "请求 JSON 格式或字段类型无效"));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> handleStatus(ResponseStatusException exception) {
        String message = exception.getReason() == null ? "工作流请求处理失败" : exception.getReason();
        return ResponseEntity.status(exception.getStatusCode()).body(Map.of("message", message));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, String>> handleValidation(MethodArgumentNotValidException exception) {
        String message = exception.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getDefaultMessage() == null ? "工作流请求参数无效" : error.getDefaultMessage())
                .findFirst()
                .orElse("工作流请求参数无效");
        return ResponseEntity.badRequest().body(Map.of("message", message));
    }
}
