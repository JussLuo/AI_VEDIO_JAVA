package com.ai168.vedio.service.impl;

import cn.hutool.core.util.IdUtil;
import com.ai168.vedio.dto.CreateImageTaskRequest;
import com.ai168.vedio.dto.ImageModelSnapshot;
import com.ai168.vedio.entity.ImageTask;
import com.ai168.vedio.entity.Shot;
import com.ai168.vedio.mapper.ImageTaskMapper;
import com.ai168.vedio.mapper.ProjectMapper;
import com.ai168.vedio.mapper.ScriptMapper;
import com.ai168.vedio.mapper.ShotMapper;
import com.ai168.vedio.service.ImageReferencePreparer;
import com.ai168.vedio.service.ImageTaskProcessor;
import com.ai168.vedio.service.ImageTaskService;
import com.ai168.vedio.service.ImageGenerationClient;
import com.ai168.vedio.service.ImageProviders;
import com.ai168.vedio.service.OpenAiImageParameters;
import com.ai168.vedio.service.TaskErrorMessages;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.web.server.ResponseStatusException;

/** 先保存图片输入，付费提交由后台队列独立进行。 */
@Service
public class ImageTaskServiceImpl implements ImageTaskService {
    private static final List<String> RESOLUTIONS = List.of("1K", "2K", "4K");
    private static final List<String> ASPECT_RATIOS = List.of(
            "match_input_image", "1:1", "2:3", "3:2", "3:4", "4:3",
            "4:5", "5:4", "9:16", "16:9", "21:9");
    private final ImageTaskMapper taskMapper;
    private final ProjectMapper projectMapper;
    private final ShotMapper shotMapper;
    private final ScriptMapper scriptMapper;
    private final ImageReferencePreparer referencePreparer;
    private final ObjectMapper objectMapper;
    private final ImageGenerationClient client;
    private final OpenAiImageParameters parameters;
    private final ImageTaskProcessor processor;
    private final Environment environment;

    public ImageTaskServiceImpl(
            ImageTaskMapper taskMapper,
            ProjectMapper projectMapper,
            ShotMapper shotMapper,
            ScriptMapper scriptMapper,
            ImageReferencePreparer referencePreparer,
            ObjectMapper objectMapper,
            ImageGenerationClient client,
            ImageTaskProcessor processor,
            OpenAiImageParameters parameters,
            Environment environment) {
        this.taskMapper = taskMapper;
        this.projectMapper = projectMapper;
        this.shotMapper = shotMapper;
        this.scriptMapper = scriptMapper;
        this.referencePreparer = referencePreparer;
        this.objectMapper = objectMapper;
        this.client = client;
        this.processor = processor;
        this.parameters = parameters;
        this.environment = environment;
    }

    @Override
    @Transactional
    public ImageTask createTask(String projectId, CreateImageTaskRequest request) {
        validateRequest(request);
        return createSnapshotTask(projectId, request, client.snapshot(request.resolution(), request.aspectRatio()));
    }

    @Override
    @Transactional
    public ImageTask createSnapshotTask(String projectId, CreateImageTaskRequest request, ImageModelSnapshot snapshot) {
        if (taskMapper.lockProject(projectId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "项目不存在");
        }
        validateRequest(request);
        validateSnapshot(snapshot);
        validateShot(projectId, request.shotId());
        for (String assetId : request.referenceAssetIds()) {
            referencePreparer.requireProjectImage(projectId, assetId);
        }
        Instant now = Instant.now();
        ImageTask task = new ImageTask();
        task.setId(IdUtil.fastSimpleUUID());
        task.setProjectId(projectId);
        task.setShotId(request.shotId());
        task.setProvider(snapshot.provider());
        task.setModel(snapshot.model());
        task.setSize(snapshot.size());
        task.setQuality(snapshot.quality());
        task.setPrompt(request.prompt());
        task.setResolution(request.resolution());
        task.setAspectRatio(request.aspectRatio());
        task.setOutputFormat(request.outputFormat());
        task.setReferenceAssetIdsJson(toJson(request.referenceAssetIds()));
        task.setInputHash(inputHash(task));
        task.setStatus("QUEUED");
        task.setCreatedAt(now);
        task.setUpdatedAt(now);
        if (taskMapper.countActiveByInput(task) > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "已有相同输入的图片任务正在进行");
        }
        taskMapper.insert(task);
        return task;
    }

    @Override
    public Optional<ImageTask> findTaskById(String id) {
        return taskMapper.selectById(id);
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Optional<ImageTask> findFreshTaskById(String id) {
        return taskMapper.selectById(id);
    }

    @Override
    public boolean isSubmitting(String id) {
        return processor.isSubmitting(id);
    }

    @Override
    @Transactional
    public ImageTask closeReview(String projectId, String taskId, Instant expectedUpdatedAt) {
        if (taskMapper.lockProject(projectId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "项目不存在");
        }
        ImageTask task = taskMapper.selectForUpdate(taskId)
                .filter(candidate -> projectId.equals(candidate.getProjectId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "原图片任务不存在"));
        if (!ImageProviders.isDirect(task.getProvider())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该图片任务不支持手动结束待核对记录");
        }
        if ("CLOSED".equals(task.getStatus())) {
            return task;
        }
        if (!"SUBMITTING".equals(task.getStatus()) || task.getOutputAssetId() != null
                || processor.isSubmitting(taskId) || !java.util.Objects.equals(expectedUpdatedAt, task.getUpdatedAt())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "原图片任务仍在生成或状态已变化，请刷新详情");
        }
        task.setStatus("CLOSED");
        task.setErrorMessage(TaskErrorMessages.sanitize(
                "用户已结束本地待核对记录；原信息：" + java.util.Objects.toString(task.getErrorMessage(), "未记录具体原因"),
                environment));
        task.setUpdatedAt(Instant.now());
        if (taskMapper.closeReview(task, expectedUpdatedAt) != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "原图片任务已更新，请刷新详情后核对");
        }
        return task;
    }

    @Override
    public List<ImageTask> listProjectTasks(String projectId) {
        if (projectMapper.selectById(projectId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "项目不存在");
        }
        return taskMapper.selectByProjectId(projectId);
    }

    @Override
    public void processPending() {
        processor.processPending();
    }

    private void validateRequest(CreateImageTaskRequest request) {
        if (request == null || request.prompt() == null || request.prompt().isBlank()
                || request.prompt().length() > 12000
                || request.resolution() == null || !RESOLUTIONS.contains(request.resolution())
                || request.aspectRatio() == null || !ASPECT_RATIOS.contains(request.aspectRatio())
                || request.outputFormat() == null || !List.of("jpg", "png").contains(request.outputFormat())
                || request.referenceAssetIds() == null || request.referenceAssetIds().size() > 14) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "图片任务输入不完整或不符合模型要求");
        }
        if (request.shotId() != null && request.shotId().isBlank()
                || request.referenceAssetIds().stream().anyMatch(id -> id == null || id.isBlank())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "分镜或参考素材标识无效");
        }
    }

    private void validateShot(String projectId, String shotId) {
        if (shotId == null) {
            return;
        }
        Shot shot = shotMapper.selectById(shotId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "分镜不存在"));
        String ownerId = scriptMapper.selectById(shot.getScriptId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "剧本不存在"))
                .getProjectId();
        if (!projectId.equals(ownerId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "分镜不属于该项目");
        }
    }

    private void validateSnapshot(ImageModelSnapshot snapshot) {
        if (snapshot == null || snapshot.model() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "图片模型快照缺失");
        }
        boolean valid = switch (snapshot.provider() == null ? "" : snapshot.provider()) {
            case "replicate" -> ImageProviders.validModel(snapshot.provider(), snapshot.model())
                    && snapshot.size() == null && snapshot.quality() == null;
            case "openai", "relay" -> ImageProviders.validModel(snapshot.provider(), snapshot.model())
                    && parameters.validSize(snapshot.size()) && parameters.validQuality(snapshot.quality());
            default -> false;
        };
        if (!valid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "图片模型快照参数无效");
        }
    }

    private String inputHash(ImageTask task) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("model", task.getModel());
        input.put("prompt", task.getPrompt());
        input.put("resolution", task.getResolution());
        input.put("aspect_ratio", task.getAspectRatio());
        input.put("output_format", task.getOutputFormat());
        input.put("reference_asset_ids", task.getReferenceAssetIdsJson());
        if (ImageProviders.isDirect(task.getProvider())) {
            input.put("provider", task.getProvider());
            input.put("size", task.getSize());
            input.put("quality", task.getQuality());
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(objectMapper.writeValueAsBytes(input)));
        } catch (NoSuchAlgorithmException | JsonProcessingException exception) {
            throw new IllegalStateException("无法计算图片输入摘要");
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("无法保存图片输入快照");
        }
    }
}
