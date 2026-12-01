package com.ai168.vedio.service.impl;

import com.ai168.vedio.dto.CreateImageTaskRequest;
import com.ai168.vedio.dto.ImageModelSnapshot;
import com.ai168.vedio.dto.CreateRenderRequest;
import com.ai168.vedio.dto.CreateVideoTaskRequest;
import com.ai168.vedio.dto.WorkflowDispatchRequest;
import com.ai168.vedio.dto.WorkflowInputReference;
import com.ai168.vedio.dto.WorkflowNodeInputSnapshot;
import com.ai168.vedio.dto.WorkflowNodeView;
import com.ai168.vedio.dto.WorkflowResultView;
import com.ai168.vedio.dto.WorkflowTaskProgress;
import com.ai168.vedio.dto.WorkflowTaskReference;
import com.ai168.vedio.entity.ImageTask;
import com.ai168.vedio.entity.RenderTask;
import com.ai168.vedio.entity.Shot;
import com.ai168.vedio.entity.VideoTask;
import com.ai168.vedio.service.ImageReferencePreparer;
import com.ai168.vedio.service.ImageTaskService;
import com.ai168.vedio.service.ImageProviders;
import com.ai168.vedio.service.RenderTaskService;
import com.ai168.vedio.service.VideoTaskService;
import com.ai168.vedio.service.WorkflowExecutionResources;
import com.ai168.vedio.service.WorkflowShotBinder;
import com.ai168.vedio.service.WorkflowSnapshotGraph;
import com.ai168.vedio.service.WorkflowTaskGateway;
import com.ai168.vedio.service.TaskErrorMessages;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

/** 下层数据库排队网关，任务引用由调用方在相同事务中持久化。 */
@Component
public class WorkflowTaskGatewayImpl implements WorkflowTaskGateway {
    private final ImageTaskService images;
    private final VideoTaskService videos;
    private final RenderTaskService renders;
    private final ImageReferencePreparer references;
    private final WorkflowExecutionResources resources;
    private final WorkflowShotBinder binder;
    private final Environment environment;

    public WorkflowTaskGatewayImpl(
            ImageTaskService images,
            VideoTaskService videos,
            RenderTaskService renders,
            ImageReferencePreparer references,
            WorkflowExecutionResources resources,
            WorkflowShotBinder binder,
            Environment environment) {
        this.images = images;
        this.videos = videos;
        this.renders = renders;
        this.references = references;
        this.resources = resources;
        this.binder = binder;
        this.environment = environment;
    }

    @Override
    public WorkflowTaskReference enqueue(WorkflowDispatchRequest request) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("工作流任务创建和引用绑定必须在同一事务中执行");
        }
        return switch (request.input().type()) {
            case "IMAGE" -> enqueueImage(request);
            case "VIDEO" -> enqueueVideo(request);
            case "RENDER" -> enqueueRender(request);
            default -> throw invalid("执行快照中的任务类型不支持");
        };
    }

    private WorkflowTaskReference enqueueImage(WorkflowDispatchRequest request) {
        WorkflowNodeInputSnapshot input = request.input();
        Map<String, Object> config = input.config();
        String provider = (String) config.getOrDefault("provider", "replicate");
        if (!java.util.Objects.equals(input.model(), resources.imageModel(provider))) {
            throw invalid("本机图片模型配置已改变，请重新预览后明确执行");
        }
        String shotId = input.shot() == null ? null : binder.bindShot(request.execution(), input.shot()).getId();
        Set<String> assetIds = new LinkedHashSet<>();
        for (WorkflowInputReference reference : input.inputs()) {
            WorkflowResultView result = resolve(request, reference);
            if (!"IMAGE".equals(result.type())) {
                throw invalid("图片参考输入必须为托管图片");
            }
            assetIds.add(result.id());
        }
        ImageTask task = images.createSnapshotTask(request.execution().getProjectId(), new CreateImageTaskRequest(
                input.prompt(), (String) config.get("resolution"), (String) config.get("aspectRatio"),
                (String) config.get("outputFormat"), List.copyOf(assetIds), shotId),
                new ImageModelSnapshot(provider,
                        input.model(), (String) config.get("size"), (String) config.get("quality")));
        return new WorkflowTaskReference("IMAGE", task.getId());
    }

    private WorkflowTaskReference enqueueVideo(WorkflowDispatchRequest request) {
        WorkflowNodeInputSnapshot input = request.input();
        Shot shot = binder.bindShot(request.execution(), input.shot());
        Map<String, String> portAssets = new HashMap<>();
        for (WorkflowInputReference reference : input.inputs()) {
            WorkflowResultView result = resolve(request, reference);
            if (!"IMAGE".equals(result.type())) {
                throw invalid("视频首尾帧和参考图必须为托管图片");
            }
            String assetId = references
                    .prepareForShot(request.execution().getProjectId(), shot.getId(), result.id())
                    .getId();
            if (portAssets.put(reference.port(), assetId) != null) {
                throw invalid("视频每个图片端口最多连接一个来源");
            }
        }
        Map<String, Object> config = input.config();
        Long seed = config.get("seed") instanceof Number number ? number.longValue() : null;
        VideoTask task = videos.createTask(shot.getId(), new CreateVideoTaskRequest(
                portAssets.get("firstFrame"), portAssets.get("lastFrame"), portAssets.get("referenceImage"),
                input.model(), input.prompt(), ((Number) config.get("durationSeconds")).intValue(),
                (String) config.get("resolution"), (String) config.get("aspectRatio"),
                (Boolean) config.get("generateAudio"), seed));
        return new WorkflowTaskReference("VIDEO", task.getId());
    }

    private WorkflowTaskReference enqueueRender(WorkflowDispatchRequest request) {
        String scriptId = binder.bindScript(request.execution());
        WorkflowSnapshotGraph graph = new WorkflowSnapshotGraph(binder.graph(request.execution()));
        List<RenderClip> clips = new ArrayList<>();
        Set<Integer> numbers = new HashSet<>();
        for (WorkflowInputReference input : request.input().inputs()) {
            WorkflowResultView result = resolve(request, input);
            if (!"VIDEO".equals(result.type())) {
                throw invalid("成片输入必须为成功视频任务");
            }
            VideoTask task = videos.findTaskById(result.id()).orElseThrow(() -> invalid("所选视频任务不存在"));
            Shot shot = resources.requireVideoShot(task);
            List<WorkflowNodeView> graphShots = graph.contextShots(input.sourceKey());
            if (graphShots.size() != 1 || !scriptId.equals(shot.getScriptId())) {
                throw invalid("成片视频必须关联当前工作流快照的分镜");
            }
            int number = ((Number) graphShots.getFirst().config().get("shotNumber")).intValue();
            if (number != shot.getShotNumber() || !numbers.add(number)) {
                throw invalid("成片分镜不匹配或重复选择同一分镜");
            }
            clips.add(new RenderClip(shot.getId(), task.getId(), number));
        }
        clips.sort(Comparator.comparingInt(RenderClip::number));
        RenderTask task = renders.createWorkflowRender(scriptId,
                clips.stream().map(RenderClip::shotId).toList(),
                new CreateRenderRequest(clips.stream().map(RenderClip::videoId).toList()));
        return new WorkflowTaskReference("RENDER", task.getId());
    }

    private WorkflowResultView resolve(WorkflowDispatchRequest request, WorkflowInputReference input) {
        WorkflowResultView result = input.result() == null ? request.results().get(input.sourceKey()) : input.result();
        if (result == null) {
            throw invalid("执行快照的必要来源尚未成功");
        }
        return resources.requireResult(request.execution().getProjectId(), result);
    }

    @Override
    public WorkflowTaskProgress inspect(String projectId, WorkflowTaskReference reference) {
        try {
            return switch (reference.taskType()) {
                case "IMAGE" -> inspectImage(projectId, reference.taskId());
                case "VIDEO" -> inspectVideo(projectId, reference.taskId());
                case "RENDER" -> inspectRender(projectId, reference.taskId());
                default -> needsReview("已绑定任务类型异常，请核对原任务");
            };
        } catch (ResponseStatusException exception) {
            return needsReview("已绑定任务的托管结果不可用，请核对原任务");
        }
    }

    private WorkflowTaskProgress inspectImage(String projectId, String taskId) {
        boolean submitting = images.isSubmitting(taskId);
        ImageTask task = images.findTaskById(taskId).orElse(null);
        if (task == null || !projectId.equals(task.getProjectId())) {
            return needsReview("已绑定图片任务不存在或项目不匹配，请核对原任务");
        }
        if (ImageProviders.isDirect(task.getProvider()) && "SUBMITTING".equals(task.getStatus())) {
            if (submitting) {
                return new WorkflowTaskProgress("RUNNING", null, null);
            }
            ImageTask fresh = images.findFreshTaskById(taskId).orElse(null);
            if (fresh != null && (!"SUBMITTING".equals(fresh.getStatus()) || images.isSubmitting(taskId))) {
                // 提交刚完成时不混用事务旧快照与新素材，下一次轮询读取同一已提交版本。
                return new WorkflowTaskProgress("RUNNING", null, null);
            }
            String detail = TaskErrorMessages.sanitize(task.getErrorMessage(), environment);
            return needsReview(detail == null || detail.isBlank()
                    ? ImageProviders.label(task.getProvider()) + " 图片提交已中断或结果需核对，请查看执行历史中的原任务详情"
                    : detail + "；请查看原任务详情核对结果");
        }
        WorkflowResultView result = "SUCCEEDED".equals(task.getStatus())
                ? resources.requireImage(projectId, task.getOutputAssetId()) : null;
        return progress(task.getStatus(), result, task.getErrorMessage());
    }

    private WorkflowTaskProgress inspectVideo(String projectId, String taskId) {
        VideoTask task = videos.findTaskById(taskId).orElse(null);
        if (task == null) {
            return needsReview("已绑定视频任务不存在，请核对原任务");
        }
        resources.requireScriptOwner(projectId, resources.requireVideoShot(task).getScriptId());
        WorkflowResultView result = "SUCCEEDED".equals(task.getStatus())
                ? resources.requireResult(projectId, WorkflowExecutionResources.result("VIDEO", taskId)) : null;
        return progress(task.getStatus(), result, task.getErrorMessage());
    }

    private WorkflowTaskProgress inspectRender(String projectId, String taskId) {
        RenderTask task = renders.findRenderById(taskId).orElse(null);
        if (task == null) {
            return needsReview("已绑定成片任务不存在，请核对原任务");
        }
        resources.requireScriptOwner(projectId, task.getScriptId());
        WorkflowResultView result = "SUCCEEDED".equals(task.getStatus())
                ? resources.requireResult(projectId, WorkflowExecutionResources.result("RENDER", taskId)) : null;
        return progress(task.getStatus(), result, task.getErrorMessage());
    }

    private WorkflowTaskProgress progress(String status, WorkflowResultView result, String errorMessage) {
        if ("SUCCEEDED".equals(status) && result != null) {
            return new WorkflowTaskProgress("SUCCEEDED", result, null);
        }
        if (Set.of("FAILED", "CANCELED", "CANCELLED", "CLOSED").contains(status)) {
            String detail = TaskErrorMessages.sanitize(errorMessage, environment);
            return new WorkflowTaskProgress("FAILED", null, detail == null || detail.isBlank()
                    ? "原任务已失败或结束，请查看执行历史中的原任务详情" : detail);
        }
        if (Set.of("QUEUED", "PROCESSING", "RENDERING", "RUNNING").contains(status)) {
            return new WorkflowTaskProgress("RUNNING", null, null);
        }
        return needsReview("下层任务提交或状态需核对，只查询原任务并停止下游");
    }

    private WorkflowTaskProgress needsReview(String message) {
        return new WorkflowTaskProgress("NEEDS_REVIEW", null, TaskErrorMessages.sanitize(message, environment));
    }

    private ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private record RenderClip(String shotId, String videoId, int number) {
    }
}
