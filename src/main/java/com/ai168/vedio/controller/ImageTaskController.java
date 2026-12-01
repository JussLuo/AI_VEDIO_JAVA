package com.ai168.vedio.controller;

import com.ai168.vedio.dto.CreateImageTaskRequest;
import com.ai168.vedio.entity.ImageTask;
import com.ai168.vedio.service.ImageTaskService;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** 项目图片任务的 REST 资源，仅公开输入与素材标识。 */
@RestController
public class ImageTaskController {
    private final ImageTaskService taskService;

    public ImageTaskController(ImageTaskService taskService) {
        this.taskService = taskService;
    }

    @PostMapping("/api/projects/{projectId}/image-tasks")
    public ResponseEntity<ImageTask> createTask(@PathVariable String projectId, @Valid @RequestBody CreateImageTaskRequest request) {
        ImageTask task = taskService.createTask(projectId, request);
        return ResponseEntity.accepted()
                .location(URI.create("/api/image-tasks/" + task.getId()))
                .body(task);
    }

    @GetMapping("/api/projects/{projectId}/image-tasks")
    public List<ImageTask> listProjectTasks(@PathVariable String projectId) {
        return taskService.listProjectTasks(projectId);
    }

    @GetMapping("/api/image-tasks/{id}")
    public ImageTask getTask(@PathVariable String id) {
        return taskService.findTaskById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "图片任务不存在"));
    }
}
