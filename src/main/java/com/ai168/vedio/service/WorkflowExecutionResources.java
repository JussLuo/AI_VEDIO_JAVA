package com.ai168.vedio.service;

import com.ai168.vedio.dto.WorkflowResultView;
import com.ai168.vedio.entity.RenderTask;
import com.ai168.vedio.entity.Shot;
import com.ai168.vedio.entity.VideoTask;
import com.ai168.vedio.mapper.ScriptMapper;
import com.ai168.vedio.mapper.ShotMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** 规划时只读取同项目已完成且真实托管的输出，避免把资源标识当成可信成功状态。 */
@Component
public class WorkflowExecutionResources {
    private final ImageReferencePreparer images;
    private final ImageGenerationClient imageClient;
    private final VideoTaskService videos;
    private final RenderTaskService renders;
    private final ShotMapper shots;
    private final ScriptMapper scripts;
    private final VideoFileStorage videoStorage;
    private final RenderFileStorage renderStorage;

    public WorkflowExecutionResources(
            ImageReferencePreparer images,
            ImageGenerationClient imageClient,
            VideoTaskService videos,
            RenderTaskService renders,
            ShotMapper shots,
            ScriptMapper scripts,
            VideoFileStorage videoStorage,
            RenderFileStorage renderStorage) {
        this.images = images;
        this.imageClient = imageClient;
        this.videos = videos;
        this.renders = renders;
        this.shots = shots;
        this.scripts = scripts;
        this.videoStorage = videoStorage;
        this.renderStorage = renderStorage;
    }

    public String imageModel() {
        return imageClient.configuration().model();
    }

    public String imageModel(String provider) {
        return imageClient.configuration(provider).model();
    }

    public boolean imageConfigured() {
        return imageClient.isConfigured();
    }

    public boolean imageConfigured(String provider) {
        return provider == null ? imageClient.configuration().configured()
                : imageClient.configuration(provider).configured();
    }

    public String imageConfigurationMessage() {
        return imageClient.configuration().configurationMessage();
    }

    public String imageConfigurationMessage(String provider) {
        return provider == null ? imageClient.configuration().configurationMessage()
                : imageClient.configuration(provider).configurationMessage();
    }

    public WorkflowResultView requireImage(String projectId, String assetId) {
        images.requireProjectImage(projectId, assetId);
        return result("IMAGE", assetId);
    }

    public WorkflowResultView requireResult(String projectId, WorkflowResultView candidate) {
        if (candidate == null || candidate.id() == null || candidate.type() == null) {
            throw invalid("来源结果缺少托管资源标识");
        }
        switch (candidate.type()) {
            case "IMAGE" -> requireImage(projectId, candidate.id());
            case "VIDEO" -> {
                VideoTask task = videos.findTaskById(candidate.id()).orElseThrow(() -> invalid("来源视频任务不存在"));
                requireScriptOwner(projectId, requireVideoShot(task).getScriptId());
                if (!"SUCCEEDED".equals(task.getStatus())) {
                    throw invalid("来源视频任务尚未成功");
                }
                videoStorage.pathFor(task.getOutputPath());
            }
            case "RENDER" -> {
                RenderTask task = renders.findRenderById(candidate.id()).orElseThrow(() -> invalid("来源成片任务不存在"));
                requireScriptOwner(projectId, task.getScriptId());
                if (!"SUCCEEDED".equals(task.getStatus())) {
                    throw invalid("来源成片任务尚未成功");
                }
                renderStorage.read(task.getOutputPath());
            }
            default -> throw invalid("来源结果类型不支持");
        }
        return result(candidate.type(), candidate.id());
    }

    public Shot requireVideoShot(VideoTask task) {
        return shots.selectById(task.getShotId()).orElseThrow(() -> invalid("来源视频的分镜不存在"));
    }

    public void requireScriptOwner(String projectId, String scriptId) {
        String owner = scripts.selectById(scriptId).orElseThrow(() -> invalid("来源剧本不存在")).getProjectId();
        if (!projectId.equals(owner)) {
            throw invalid("来源资源必须属于同一项目");
        }
    }

    public static WorkflowResultView result(String type, String id) {
        if (type == null || id == null) {
            return null;
        }
        String path = switch (type) {
            case "IMAGE" -> "/api/assets/";
            case "VIDEO" -> "/api/video-tasks/";
            case "RENDER" -> "/api/renders/";
            default -> throw new IllegalArgumentException("输出资源类型不支持");
        };
        return new WorkflowResultView(type, id, path + id + "/content");
    }

    private ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
