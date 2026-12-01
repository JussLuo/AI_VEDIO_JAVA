package com.ai168.vedio.controller;

import com.ai168.vedio.dto.*;
import com.ai168.vedio.service.SoundJson;
import com.ai168.vedio.service.SoundService;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Path;
import java.util.List;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** 声音计划与批次独立 REST 接口。 */
@RestController
@RequestMapping("/api")
public class SoundController {
    private final SoundService service;
    private final SoundJson json;

    public SoundController(SoundService service, SoundJson json) {
        this.service = service;
        this.json = json;
    }

    @GetMapping("/workflows/{id}/sound-plans")
    public SoundPlan plan(@PathVariable String id) {
        return service.getPlan(id);
    }

    @PutMapping("/workflows/{id}/sound-plans")
    public SoundPlan savePlan(@PathVariable String id, @RequestBody JsonNode body) {
        return service.savePlan(id, json.request(body, SoundPlan.class));
    }

    @GetMapping("/projects/{id}/voices")
    public List<SoundVoice> voices(@PathVariable String id) {
        return service.getVoices(id);
    }

    @PutMapping("/projects/{id}/voices")
    public List<SoundVoice> saveVoices(@PathVariable String id, @RequestBody JsonNode body) {
        return service.saveVoices(id, List.of(json.request(body, SoundVoice[].class)));
    }

    @PostMapping("/workflows/{id}/sound-previews")
    public SoundPreview preview(@PathVariable String id, @RequestBody JsonNode body) {
        return service.preview(id, json.request(body, CreateSoundExecutionRequest.class));
    }

    @PostMapping("/workflows/{id}/sound-executions")
    public ResponseEntity<SoundExecutionView> create(@PathVariable String id, @RequestBody JsonNode body) {
        return ResponseEntity.accepted().body(service.create(id, json.request(body, CreateSoundExecutionRequest.class)));
    }

    @GetMapping("/workflows/{id}/sound-executions")
    public List<SoundExecutionView> list(@PathVariable String id) {
        return service.list(id);
    }

    @GetMapping("/sound-executions/{id}")
    public SoundExecutionView execution(@PathVariable String id) {
        return service.getExecution(id);
    }

    @PostMapping("/sound-executions/{id}/tasks/{taskId}/retries")
    public SoundExecutionView retry(@PathVariable String id, @PathVariable String taskId) {
        return service.retry(id, taskId);
    }

    @PostMapping("/sound-executions/{id}/retries")
    public SoundExecutionView retryAll(@PathVariable String id, @RequestBody JsonNode body) {
        return service.retryAll(id, json.request(body, CreateSoundRetryRequest.class));
    }

    @GetMapping("/sound-tasks/{id}/content")
    public ResponseEntity<Resource> taskContent(@PathVariable String id) {
        return content(service.taskContent(id));
    }

    @GetMapping("/sound-executions/{id}/content")
    public ResponseEntity<Resource> executionContent(@PathVariable String id) {
        return content(service.executionContent(id));
    }

    private ResponseEntity<Resource> content(Path path) {
        String filename = path.getFileName().toString();
        String extension = filename.substring(filename.lastIndexOf('.') + 1);
        MediaType type = MediaType.parseMediaType(switch (extension) {
            case "mp4" -> "video/mp4";
            case "mp3" -> "audio/mpeg";
            case "flac" -> "audio/flac";
            case "ogg" -> "audio/ogg";
            case "m4a" -> "audio/mp4";
            default -> "audio/wav";
        });
        return ResponseEntity.ok().contentType(type).body(new FileSystemResource(path));
    }
}
