package com.ai168.vedio.service;

import cn.hutool.core.util.IdUtil;
import com.ai168.vedio.entity.SoundTask;
import com.ai168.vedio.mapper.SoundMapper;
import com.ai168.vedio.mapper.VideoTaskMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;

/** 单任务认领后在事务外执行网络与 FFmpeg，避免长时间占用数据库锁。 */
@Service
public class SoundTaskWorker {
    private final SoundMapper mapper;
    private final SoundGenerationClient client;
    private final AudioFileStorage storage;
    private final AudioMixer mixer;
    private final VideoTaskMapper videos;
    private final VideoFileStorage videoStorage;
    private final FfmpegRenderer renderer;
    private final ObjectMapper json;
    private final SoundSubmissionQueue queue;

    public SoundTaskWorker(
            SoundMapper mapper,
            SoundGenerationClient client,
            AudioFileStorage storage,
            AudioMixer mixer,
            VideoTaskMapper videos,
            VideoFileStorage videoStorage,
            FfmpegRenderer renderer,
            ObjectMapper json) {
        this(mapper, client, storage, mixer, videos, videoStorage, renderer, json, null);
    }

    @Autowired
    public SoundTaskWorker(
            SoundMapper mapper,
            SoundGenerationClient client,
            AudioFileStorage storage,
            AudioMixer mixer,
            VideoTaskMapper videos,
            VideoFileStorage videoStorage,
            FfmpegRenderer renderer,
            ObjectMapper json,
            SoundSubmissionQueue queue) {
        this.mapper = mapper;
        this.client = client;
        this.storage = storage;
        this.mixer = mixer;
        this.videos = videos;
        this.videoStorage = videoStorage;
        this.renderer = renderer;
        this.json = json;
        this.queue = queue;
    }

    public void processPending() {
        mapper.recoverClaims(Instant.now().minusSeconds(1800));
        for (SoundTask task : mapper.pending()) {
            advance(task.getId());
        }
    }

    public void advance(String taskId) {
        SoundTask task = mapper.task(taskId).orElse(null);
        if (task == null || task.getClaimToken() != null || !List.of("WAITING", "RUNNING").contains(task.getStatus())) {
            return;
        }
        if ("WAITING".equals(task.getStatus()) && !mapper.execution(task.getExecutionId())
                .map(execution -> List.of("RUNNING", "FAILED").contains(execution.getStatus())).orElse(false)) {
            return;
        }
        if ("WAITING".equals(task.getStatus()) && mapper.tasks(task.getExecutionId()).stream()
                .anyMatch(item -> "NEEDS_REVIEW".equals(item.getStatus()))) {
            // 恢复认领产生的待核对任务也必须暂停同批次尚未提交的收费任务。
            refreshExecution(task.getExecutionId());
            return;
        }
        try {
            for (JsonNode id : json.readTree(task.getDependenciesJson())) {
                SoundTask dependency = mapper.task(id.asText()).orElseThrow();
                if (!"SUCCEEDED".equals(dependency.getStatus())) {
                    refreshExecution(task.getExecutionId());
                    return;
                }
            }
            String token = IdUtil.fastSimpleUUID();
            if (mapper.claim(taskId, token, Instant.now()) != 1) {
                return;
            }
            // 认领前的快照可能已被另一工作器完成提交；必须重读再判断提交或查询。
            task = mapper.task(taskId).orElseThrow();
            if (!token.equals(task.getClaimToken())) {
                task.setClaimToken(null);
                return;
            }
            JsonNode parameters = json.readTree(task.getParametersJson());
            if ("MIX".equals(task.getType())) {
                mix(task, parameters);
            } else if ("FINAL".equals(task.getType())) {
                render(task, parameters);
            } else {
                generate(task, parameters);
            }
        } catch (SoundApiException exception) {
            if (exception.isConcurrencyLimited() && !exception.isUncertain() && queue != null) {
                deferForQuota(task);
            } else if (task.getProviderTaskId() != null && exception.isRetryable()) {
                task.setStatus("RUNNING");
                task.setErrorMessage("声音供应商暂时不可用，将继续查询原任务");
            } else if (task.getProviderTaskId() != null) {
                task.setStatus("NEEDS_REVIEW");
                task.setRetryable(false);
                task.setErrorMessage("供应商查询被拒绝，原任务状态待核对，禁止重新提交收费");
            } else {
                task.setStatus(exception.isUncertain() ? "NEEDS_REVIEW" : "FAILED");
                task.setRetryable(exception.isRetryable() && !exception.isUncertain());
                task.setErrorMessage(exception.isUncertain() ? "提交结果待核对，禁止自动重复收费"
                        : "声音供应商处理失败，请核对后重试");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            if (List.of("DIALOGUE", "EFFECT", "MUSIC").contains(task.getType())) {
                task.setStatus(task.getProviderTaskId() == null ? "NEEDS_REVIEW" : "RUNNING");
                task.setRetryable(false);
                task.setErrorMessage("声音处理已中断，保留原任务，禁止重复提交收费");
            } else {
                failLocal(task, "声音处理已中断");
            }
        } catch (Exception exception) {
            if (task.getProviderTaskId() != null && !"MIX".equals(task.getType()) && !"FINAL".equals(task.getType())) {
                task.setStatus("RUNNING");
                task.setErrorMessage("已生成的音频暂未保存，将继续查询原任务");
            } else if (List.of("DIALOGUE", "EFFECT", "MUSIC").contains(task.getType())) {
                task.setStatus("NEEDS_REVIEW");
                task.setErrorMessage("声音提交结果待核对，禁止自动重复收费");
            } else {
                failLocal(task, "本机声音合成失败，请检查文件与 FFmpeg");
            }
        } finally {
            if (task.getClaimToken() != null) {
                if (queue != null && List.of("DIALOGUE", "EFFECT", "MUSIC").contains(task.getType())
                        && List.of("SUCCEEDED", "FAILED").contains(task.getStatus())) {
                    queue.release(task.getId());
                }
                task.setUpdatedAt(Instant.now());
                mapper.finishTask(task);
                refreshExecution(task.getExecutionId());
            }
        }
    }

    private void generate(SoundTask task, JsonNode parameters) throws Exception {
        if (task.getProviderTaskId() == null) {
            if (queue != null && !queue.acquire(task.getId())) {
                task.setStatus("WAITING");
                task.setRetryable(false);
                task.setErrorMessage("排队等待供应商生成名额或并发限额冷却");
                return;
            }
            String providerId = client.submit(new SoundGenerationClient.Request(task.getType(),
                    parameters.path("text").asText(), parameters.path("voiceId").asText(null),
                    parameters.path("speed").asDouble(1), parameters.path("emotion").asText("neutral"),
                    parameters.path("durationSeconds").asDouble(0)));
            if (providerId == null || providerId.isBlank()) {
                throw new SoundApiException("供应商任务标识缺失", false, true);
            }
            task.setProviderTaskId(providerId);
            task.setStatus("RUNNING");
            return;
        }
        if (queue != null) {
            queue.retainIfUntracked(task.getId());
        }
        SoundGenerationClient.Prediction prediction = client.query(task.getProviderTaskId());
        if ("SUCCEEDED".equals(prediction.status())) {
            if (queue != null) {
                queue.release(task.getId());
            }
            task.setOutputPath(storage.save(task.getId(), prediction.outputUrl()));
            try {
                mixer.verifyAudio(storage.pathFor(task.getOutputPath()));
                double duration = mixer.duration(storage.pathFor(task.getOutputPath()));
                if (!Double.isFinite(duration) || duration <= 0) {
                    throw new java.io.IOException("音频时长无效");
                }
            } catch (java.io.IOException exception) {
                task.setStatus("NEEDS_REVIEW");
                task.setErrorMessage("供应商音频无法正常解码，请核对原任务；原文件已保留");
                return;
            }
            task.setStatus("SUCCEEDED");
            task.setErrorMessage(null);
        } else if ("FAILED".equals(prediction.status())) {
            if (prediction.concurrencyLimited() && queue != null) {
                deferForQuota(task);
            } else {
                task.setStatus("FAILED");
                task.setRetryable(true);
                task.setErrorMessage("声音供应商明确返回失败，可手动重试");
            }
        } else {
            task.setStatus("RUNNING");
        }
    }

    private void mix(SoundTask task, JsonNode parameters) throws Exception {
        List<AudioMixer.Track> tracks = new ArrayList<>();
        for (JsonNode specification : parameters.path("tracks")) {
            SoundTask source = mapper.task(specification.path("taskId").asText()).orElseThrow();
            Path path = storage.pathFor(source.getOutputPath());
            double start = specification.path("startSeconds").asDouble();
            double end = specification.path("endSeconds").asDouble();
            double speed = 1.0;
            if ("DIALOGUE".equals(specification.path("type").asText())) {
                speed = Math.max(1.0, mixer.duration(path) / (end - start));
                if (speed > 1.25) {
                    task.setStatus("NEEDS_REVIEW");
                    task.setErrorMessage("对白超过时间窗，1.25倍语速仍放不下，请调整台词或时间；原音频已保留");
                    return;
                }
            }
            tracks.add(new AudioMixer.Track(path, start, end, specification.path("volume").asDouble(),
                    specification.path("telephone").asBoolean(), specification.path("loop").asBoolean(),
                    Math.min(speed, 1.25), specification.path("type").asText()));
        }
        Path video = videoStorage.pathFor(videos.selectById(parameters.path("videoTaskId").asText())
                .orElseThrow().getOutputPath());
        Path output = storage.target(task.getId(), "mp4");
        mixer.mix(video, tracks, output);
        task.setOutputPath(output.getFileName().toString());
        task.setStatus("SUCCEEDED");
        task.setErrorMessage(null);
    }

    private void render(SoundTask task, JsonNode parameters) throws Exception {
        List<Path> clips = new ArrayList<>();
        for (JsonNode id : parameters.path("mixedTaskIds")) {
            clips.add(storage.pathFor(mapper.task(id.asText()).orElseThrow().getOutputPath()));
        }
        Path output = storage.target(task.getId(), "mp4");
        renderer.render(clips, output);
        task.setOutputPath(output.getFileName().toString());
        task.setStatus("SUCCEEDED");
        task.setErrorMessage(null);
    }

    private void failLocal(SoundTask task, String message) {
        task.setStatus("FAILED");
        task.setRetryable(true);
        task.setErrorMessage(message);
    }

    private void deferForQuota(SoundTask task) {
        try {
            queue.defer(task);
        } catch (RuntimeException exception) {
            if (task.getProviderTaskId() != null) {
                task.setStatus("RUNNING");
                task.setRetryable(false);
                task.setErrorMessage("限额退避暂未保存，将继续查询原供应商任务");
            } else {
                task.setStatus("FAILED");
                task.setRetryable(true);
                task.setErrorMessage("排队状态保存失败，原提交已被拒绝，请稍后手动重试");
            }
            return;
        }
        // 退避事务已经清理认领，批次刷新在事务结束后执行，避免锁顺序反转。
        refreshExecution(task.getExecutionId());
    }

    private void refreshExecution(String executionId) {
        mapper.refreshExecutionStatus(executionId, Instant.now());
    }
}
