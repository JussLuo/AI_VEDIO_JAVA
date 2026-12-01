package com.ai168.vedio.service.impl;

import cn.hutool.core.util.IdUtil;
import com.ai168.vedio.dto.CreateVideoTaskRequest;
import com.ai168.vedio.entity.Asset;
import com.ai168.vedio.entity.Shot;
import com.ai168.vedio.entity.VideoTask;
import com.ai168.vedio.mapper.AssetMapper;
import com.ai168.vedio.mapper.ShotMapper;
import com.ai168.vedio.mapper.VideoTaskMapper;
import com.ai168.vedio.service.AssetFileStorage;
import com.ai168.vedio.service.ReplicateVideoClient;
import com.ai168.vedio.service.VideoApiException;
import com.ai168.vedio.service.VideoGenerationGateway;
import com.ai168.vedio.service.VideoModelCatalog;
import com.ai168.vedio.service.VideoFileStorage;
import com.ai168.vedio.service.VideoTaskService;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class VideoTaskServiceImpl implements VideoTaskService {
    private static final Logger LOGGER = LoggerFactory.getLogger(VideoTaskServiceImpl.class);
    private static final int MAX_DOWNLOAD_ATTEMPTS = 3;
    private static final Pattern DOWNLOAD_RETRY_MESSAGE = Pattern.compile(
            "视频结果下载暂时失败（第([12])/3次），将重试");
    private final ShotMapper shotMapper;
    private final AssetMapper assetMapper;
    private final VideoTaskMapper taskMapper;
    private final VideoGenerationGateway client;
    private final VideoModelCatalog models;
    private final VideoFileStorage storage;
    private final AssetFileStorage assetStorage;

    public VideoTaskServiceImpl(
            ShotMapper shotMapper,
            AssetMapper assetMapper,
            VideoTaskMapper taskMapper,
            VideoGenerationGateway client,
            VideoFileStorage storage,
            AssetFileStorage assetStorage,
            VideoModelCatalog models) {
        this.shotMapper = shotMapper;
        this.assetMapper = assetMapper;
        this.taskMapper = taskMapper;
        this.client = client;
        this.storage = storage;
        this.assetStorage = assetStorage;
        this.models = models;
    }

    @Override
    @Transactional
    public synchronized VideoTask createTask(String shotId, CreateVideoTaskRequest request) {
        Shot shot = shotMapper.selectById(shotId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "分镜不存在"));
        if (taskMapper.countActiveByShotId(shotId) > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该镜头已有进行中的任务");
        }
        String assetId = request == null ? null : request.assetId();
        String lastFrameAssetId = request == null ? null : request.lastFrameAssetId();
        String referenceAssetId = request == null ? null : request.referenceAssetId();
        String model = request == null || request.model() == null ? VideoModelCatalog.DEFAULT_MODEL : request.model();
        if (!VideoModelCatalog.modelIds().contains(model)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "不支持的视频模型");
        }
        VideoModelCatalog.Definition definition = models.definition(model);
        String prompt = request == null || request.prompt() == null ? shot.getVideoPrompt() : request.prompt();
        int inheritedDuration = shot.getDurationSeconds();
        if (!definition.durations().isEmpty()) {
            inheritedDuration = definition.nearestDuration(inheritedDuration);
        }
        int duration = request == null || request.durationSeconds() == null
                ? inheritedDuration : request.durationSeconds();
        String resolution = request == null || request.resolution() == null
                ? definition.defaultResolution() : request.resolution();
        String aspectRatio = request == null || request.aspectRatio() == null
                ? definition.defaultAspectRatio() : request.aspectRatio();
        boolean generateAudio = request == null || request.generateAudio() == null
                ? definition.supportsAudioControl() : request.generateAudio();
        validateParameters(model, prompt, duration, resolution, aspectRatio,
                assetId, lastFrameAssetId, referenceAssetId, generateAudio, request == null ? null : request.seed());
        if (assetId != null) {
            requireModelImage(model, shotId, assetId);
        }
        if (lastFrameAssetId != null) {
            requireModelImage(model, shotId, lastFrameAssetId);
        }
        if (referenceAssetId != null) {
            requireModelImage(model, shotId, referenceAssetId);
        }
        Instant now = Instant.now();
        VideoTask task = new VideoTask();
        task.setId(IdUtil.fastSimpleUUID());
        task.setShotId(shotId);
        task.setAssetId(assetId);
        task.setLastFrameAssetId(lastFrameAssetId);
        task.setReferenceAssetId(referenceAssetId);
        task.setModel(model);
        task.setPrompt(prompt);
        task.setDurationSeconds(duration);
        task.setResolution(resolution);
        task.setAspectRatio(aspectRatio);
        task.setGenerateAudio(generateAudio);
        task.setSeed(request == null ? null : request.seed());
        task.setStatus("QUEUED");
        task.setCreatedAt(now);
        task.setUpdatedAt(now);
        taskMapper.insert(task);
        taskMapper.insertParameters(task);
        return task;
    }

    private void validateParameters(
            String model, String prompt, int duration, String resolution, String aspectRatio,
            String assetId, String lastFrameAssetId, String referenceAssetId, boolean generateAudio, Long seed) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("prompt", prompt);
        parameters.put("durationSeconds", duration);
        parameters.put("resolution", resolution);
        parameters.put("aspectRatio", aspectRatio);
        parameters.put("generateAudio", generateAudio);
        parameters.put("seed", seed);
        String error = models.parameterError(model, parameters,
                new VideoModelCatalog.Inputs(assetId != null, lastFrameAssetId != null, referenceAssetId != null));
        if (error != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, error);
        }
        if ("runninghub".equals(models.definition(model).provider())) {
            String configuration = models.configurationError(model);
            if (configuration != null) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, configuration);
            }
        }
    }

    @Override
    public Optional<VideoTask> findTaskById(String id) {
        return taskMapper.selectById(id);
    }

    @Override
    public List<VideoTask> listShotTasks(String shotId) {
        if (shotMapper.selectById(shotId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "分镜不存在");
        }
        return taskMapper.selectByShotId(shotId);
    }

    @Override
    public byte[] readVideo(String taskId) {
        VideoTask task = taskMapper.selectById(taskId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "任务不存在"));
        if (!"SUCCEEDED".equals(task.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "视频尚未生成完成");
        }
        return storage.read(task.getOutputPath());
    }

    @Scheduled(initialDelay = 5000, fixedDelay = 10000)
    public void processPending() {
        for (VideoTask task : taskMapper.selectPending()) {
            if ("QUEUED".equals(task.getStatus())) {
                submit(task);
            } else if ("PROCESSING".equals(task.getStatus())) {
                poll(task);
            }
        }
    }

    private void submit(VideoTask task) {
        task.setStatus("SUBMITTING");
        update(task);
        try {
            Shot shot = shotMapper.selectById(task.getShotId())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "分镜不存在"));
            if (task.getModel() == null) {
                task.setModel("seedance-2.0");
                task.setPrompt(shot.getVideoPrompt());
                task.setDurationSeconds(shot.getDurationSeconds());
                task.setResolution("480p");
                task.setAspectRatio("16:9");
                task.setGenerateAudio(true);
            }
            Map<String, ReplicateVideoClient.ImageData> images = new HashMap<>();
            if (task.getAssetId() != null) {
                images.put("image", loadImage(task.getShotId(), task.getAssetId()));
            }
            if (task.getLastFrameAssetId() != null) {
                images.put("last_frame_image", loadImage(task.getShotId(), task.getLastFrameAssetId()));
            }
            if (task.getReferenceAssetId() != null) {
                images.put("reference_images", loadImage(task.getShotId(), task.getReferenceAssetId()));
            }
            task.setPredictionId(client.submit(task, images));
        } catch (VideoApiException exception) {
            fail(task, exception.getMessage());
            return;
        } catch (RuntimeException exception) {
            fail(task, "提交视频生成任务失败");
            return;
        }
        task.setStatus("PROCESSING");
        update(task);
    }

    private void poll(VideoTask task) {
        try {
            ReplicateVideoClient.Prediction prediction = client.query(task);
            switch (prediction.status()) {
                case "succeeded" -> {
                    if (prediction.outputUrl() == null) {
                        fail(task, "生成结果缺少视频地址");
                        return;
                    }
                    downloadResult(task, prediction.outputUrl());
                }
                case "failed", "canceled" -> fail(task, prediction.errorMessage() == null
                        ? "视频生成失败或已取消" : prediction.errorMessage());
                case "starting", "processing" -> {
                }
                default -> fail(task, "未知视频任务状态");
            }
        } catch (VideoApiException exception) {
            if (!exception.isRetryable()) {
                fail(task, exception.getMessage());
            } else {
                LOGGER.warn("视频任务 {} 查询暂时失败，将继续轮询", task.getId());
            }
        } catch (RuntimeException exception) {
            fail(task, "视频结果同步失败，请检查服务配置或存储");
        }
    }

    private void downloadResult(VideoTask task, String outputUrl) {
        try {
            String model = task.getModel() == null ? "seedance-2.0" : task.getModel();
            String provider = models.definition(model).provider();
            task.setOutputPath(storage.save(task.getId(), outputUrl, provider));
            task.setStatus("SUCCEEDED");
            task.setErrorMessage(null);
            update(task);
        } catch (VideoApiException exception) {
            if (!exception.isRetryable()) {
                fail(task, exception.getMessage());
                return;
            }
            // 次数随错误信息写入数据库，服务重启后仍能遵守重试上限。
            Matcher matcher = DOWNLOAD_RETRY_MESSAGE.matcher(
                    task.getErrorMessage() == null ? "" : task.getErrorMessage());
            int attempts = matcher.matches() ? Integer.parseInt(matcher.group(1)) + 1 : 1;
            if (attempts >= MAX_DOWNLOAD_ATTEMPTS) {
                fail(task, "视频结果下载连续失败3次，请检查网络后恢复已有任务");
            } else {
                task.setErrorMessage("视频结果下载暂时失败（第" + attempts + "/3次），将重试");
                update(task);
                LOGGER.warn("视频任务 {} 下载暂时失败，第 {} 次，将重试", task.getId(), attempts);
            }
        }
    }

    private void requireModelImage(String model, String shotId, String assetId) {
        Asset asset = requireImage(shotId, assetId);
        if ("runninghub".equals(models.definition(model).provider())
                && !List.of("image/png", "image/jpeg").contains(asset.getMimeType())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "RunningHub视频接口需要PNG/JPEG输入图片");
        }
    }

    private Asset requireImage(String shotId, String assetId) {
        Asset asset = assetMapper.selectById(assetId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "素材不存在"));
        if (!shotId.equals(asset.getShotId())
                || !List.of("image/png", "image/jpeg", "image/webp").contains(asset.getMimeType())
                || asset.getFileSize() > 1024 * 1024
                || !assetStorage.isManaged(asset.getProjectId(), asset.getFilePath())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "首帧素材须为该镜头上传的不超过 1 MiB 的图片");
        }
        return asset;
    }

    private ReplicateVideoClient.ImageData loadImage(String shotId, String assetId) {
        Asset asset = requireImage(shotId, assetId);
        return new ReplicateVideoClient.ImageData(
                assetStorage.read(asset.getProjectId(), asset.getFilePath()), asset.getMimeType());
    }

    private void fail(VideoTask task, String message) {
        LOGGER.warn("视频任务 {} 失败，错误已记录", task.getId());
        task.setStatus("FAILED");
        task.setErrorMessage(message);
        update(task);
    }

    private void update(VideoTask task) {
        task.setUpdatedAt(Instant.now());
        taskMapper.update(task);
    }
}
