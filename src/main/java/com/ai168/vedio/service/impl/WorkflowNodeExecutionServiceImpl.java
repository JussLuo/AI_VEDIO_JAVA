package com.ai168.vedio.service.impl;

import com.ai168.vedio.dto.CloseNodeReviewRequest;
import com.ai168.vedio.dto.WorkflowNodeExecutionDetailView;
import com.ai168.vedio.dto.WorkflowNodeExecutionView;
import com.ai168.vedio.dto.WorkflowNodeInputSnapshot;
import com.ai168.vedio.dto.WorkflowResultView;
import com.ai168.vedio.dto.WorkflowTaskDetailView;
import com.ai168.vedio.entity.ImageTask;
import com.ai168.vedio.entity.RenderTask;
import com.ai168.vedio.entity.VideoTask;
import com.ai168.vedio.entity.WorkflowExecution;
import com.ai168.vedio.entity.WorkflowNodeExecution;
import com.ai168.vedio.mapper.WorkflowExecutionMapper;
import com.ai168.vedio.mapper.WorkflowNodeExecutionMapper;
import com.ai168.vedio.mapper.WorkflowNodeMapper;
import com.ai168.vedio.service.ImageTaskService;
import com.ai168.vedio.service.ImageProviders;
import com.ai168.vedio.service.RenderTaskService;
import com.ai168.vedio.service.TaskErrorMessages;
import com.ai168.vedio.service.VideoModelCatalog;
import com.ai168.vedio.service.VideoTaskService;
import com.ai168.vedio.service.WorkflowExecutionResources;
import com.ai168.vedio.service.WorkflowExecutionWorker;
import com.ai168.vedio.service.WorkflowNodeExecutionService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** 历史详情只读取绑定任务；本地结束与工作流状态更新共同提交。 */
@Service
public class WorkflowNodeExecutionServiceImpl implements WorkflowNodeExecutionService {
    private static final List<String> PARAMETER_FIELDS = List.of(
            "resolution", "aspectRatio", "outputFormat", "size", "quality", "durationSeconds",
            "designDurationSeconds", "generateAudio", "seed", "width", "height", "fps");
    private final WorkflowExecutionMapper executions;
    private final WorkflowNodeExecutionMapper nodes;
    private final WorkflowNodeMapper liveNodes;
    private final ImageTaskService images;
    private final VideoTaskService videos;
    private final RenderTaskService renders;
    private final WorkflowExecutionResources resources;
    private final WorkflowExecutionWorker worker;
    private final ObjectMapper json;
    private final Environment environment;

    public WorkflowNodeExecutionServiceImpl(
            WorkflowExecutionMapper executions,
            WorkflowNodeExecutionMapper nodes,
            WorkflowNodeMapper liveNodes,
            ImageTaskService images,
            VideoTaskService videos,
            RenderTaskService renders,
            WorkflowExecutionResources resources,
            WorkflowExecutionWorker worker,
            ObjectMapper json,
            Environment environment) {
        this.executions = executions;
        this.nodes = nodes;
        this.liveNodes = liveNodes;
        this.images = images;
        this.videos = videos;
        this.renders = renders;
        this.resources = resources;
        this.worker = worker;
        this.json = json;
        this.environment = environment;
    }

    @Override
    @Transactional(readOnly = true)
    public WorkflowNodeExecutionDetailView getDetail(String executionId, String nodeId) {
        WorkflowExecution execution = requireExecution(executionId);
        WorkflowNodeExecution node = requireNode(execution, nodes.selectById(nodeId).orElse(null));
        return detail(execution, node);
    }

    @Override
    @Transactional
    public WorkflowNodeExecutionDetailView closeReview(String executionId, String nodeId, CloseNodeReviewRequest request) {
        if (request == null || !Boolean.TRUE.equals(request.resultChecked()) || request.expectedTaskUpdatedAt() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请核对原任务并提供详情中的状态更新时间");
        }
        WorkflowExecution execution = requireExecution(executionId);
        if (executions.lockWorkflow(execution.getWorkflowId()).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "工作流不存在");
        }
        WorkflowNodeExecution node = requireNode(execution, nodes.selectForUpdate(nodeId).orElse(null));
        if (!"IMAGE".equals(node.getType()) || !"IMAGE".equals(node.getTaskType()) || node.getTaskId() == null) {
            throw conflict("该节点没有可结束的图片待核对任务");
        }
        ImageTask task = images.findFreshTaskById(node.getTaskId()).orElse(null);
        if ("FAILED".equals(node.getStatus()) && task != null && "CLOSED".equals(task.getStatus())
                && execution.getProjectId().equals(task.getProjectId()) && ImageProviders.isDirect(task.getProvider())) {
            return detail(execution, node);
        }
        if (!"NEEDS_REVIEW".equals(node.getStatus())) {
            throw conflict("节点状态已变化，请刷新详情后核对");
        }
        images.closeReview(execution.getProjectId(), node.getTaskId(), request.expectedTaskUpdatedAt());
        node.setStatus("FAILED");
        node.setOutputType(null);
        node.setOutputId(null);
        node.setErrorMessage("用户已结束本地待核对记录；重新生成前请重新预览并确认执行");
        node.setUpdatedAt(Instant.now());
        if (nodes.updateState(node, "NEEDS_REVIEW") != 1) {
            throw conflict("节点状态已变化，请刷新详情后核对");
        }
        liveNodes.writeExecutionStatus(node);
        worker.refreshExecution(execution.getWorkflowId(), executionId);
        return detail(execution, node);
    }

    private WorkflowExecution requireExecution(String id) {
        return executions.selectById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "工作流执行不存在"));
    }

    private WorkflowNodeExecution requireNode(WorkflowExecution execution, WorkflowNodeExecution node) {
        if (node == null || !execution.getId().equals(node.getExecutionId())
                || !execution.getWorkflowId().equals(node.getWorkflowId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "该执行批次的节点记录不存在");
        }
        return node;
    }

    private WorkflowNodeExecutionDetailView detail(WorkflowExecution execution, WorkflowNodeExecution node) {
        WorkflowNodeInputSnapshot input = input(node);
        TaskLookup lookup = task(execution, node);
        ResultLookup historical = historicalResult(execution, node);
        WorkflowTaskDetailView task = lookup.task();
        String model = input == null ? null : safe(input.model());
        String provider = input == null ? null : provider(input);
        if (task != null) {
            model = model == null ? task.model() : model;
            provider = provider == null ? task.provider() : provider;
        }
        String closeReason = closureBlockedReason(node, task);
        WorkflowResultView result = task != null && task.result() != null ? task.result() : historical.result();
        WorkflowNodeExecutionView nodeView = new WorkflowNodeExecutionView(
                node.getId(), node.getNodeKey(), node.getType(), node.getNodeRevision(), node.getTitle(),
                node.getStatus(), node.getTaskType(), node.getTaskId(), historical.result(), safe(node.getErrorMessage()));
        String message = lookup.message() == null ? historical.message() : lookup.message();
        if (input == null) {
            message = "历史输入快照不可用" + (message == null ? "" : "；" + message);
        }
        return new WorkflowNodeExecutionDetailView(
                execution.getId(), execution.getWorkflowId(), execution.getWorkflowRevision(), nodeView,
                node.getCreatedAt(), node.getUpdatedAt(), provider, model,
                input == null ? null : input.prompt(), parameters(input), task, result, safe(message),
                closeReason == null, closeReason);
    }

    private WorkflowNodeInputSnapshot input(WorkflowNodeExecution node) {
        try {
            return json.readValue(node.getInputSnapshotJson(), WorkflowNodeInputSnapshot.class);
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            return null;
        }
    }

    private Map<String, Object> parameters(WorkflowNodeInputSnapshot input) {
        if (input == null || input.config() == null) {
            return Map.of();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (String field : PARAMETER_FIELDS) {
            Object value = input.config().get(field);
            if (value instanceof String text && text.length() <= 128) {
                result.put(field, safe(text));
            } else if (value instanceof Boolean || value instanceof Number number && Double.isFinite(number.doubleValue())) {
                result.put(field, value);
            }
        }
        return Map.copyOf(result);
    }

    private String provider(WorkflowNodeInputSnapshot input) {
        if ("IMAGE".equals(input.type())) {
            Object provider = input.config() == null ? null : input.config().get("provider");
            return provider instanceof String text ? safe(text) : null;
        }
        return "VIDEO".equals(input.type()) ? videoProvider(input.model()) : null;
    }

    private String videoProvider(String model) {
        if (model == null) {
            return "replicate";
        }
        return VideoModelCatalog.modelIds().contains(model) ? (model.startsWith("rh-") ? "runninghub" : "replicate") : null;
    }

    private TaskLookup task(WorkflowExecution execution, WorkflowNodeExecution node) {
        if (node.getTaskId() == null || node.getTaskType() == null) {
            return new TaskLookup(null, "REUSED".equals(node.getStatus())
                    ? "该节点复用了已有结果，没有创建新的生成任务" : "该节点尚未创建原任务，请查看历史节点状态与依赖信息");
        }
        if (!node.getType().equals(node.getTaskType())) {
            return new TaskLookup(null, "原任务类型与历史节点不一致，请核对历史记录");
        }
        try {
            return switch (node.getTaskType()) {
                case "IMAGE" -> imageTask(execution.getProjectId(), node.getTaskId());
                case "VIDEO" -> videoTask(execution.getProjectId(), node.getTaskId());
                case "RENDER" -> renderTask(execution.getProjectId(), node.getTaskId());
                default -> new TaskLookup(null, "原任务引用类型不可用");
            };
        } catch (ResponseStatusException exception) {
            return new TaskLookup(null, "原任务不存在或不属于当前项目，历史记录仍可查看");
        }
    }

    private TaskLookup imageTask(String projectId, String id) {
        ImageTask task = images.findTaskById(id).orElse(null);
        if (task == null || !projectId.equals(task.getProjectId())) {
            return new TaskLookup(null, "原图片任务不存在或不属于当前项目，历史记录仍可查看");
        }
        ResultLookup result = completedResult(projectId, task.getStatus(), "IMAGE", task.getOutputAssetId());
        return new TaskLookup(new WorkflowTaskDetailView(
                "IMAGE", id, safe(task.getProvider()), safe(task.getModel()), task.getStatus(), safe(task.getPredictionId()),
                task.getCreatedAt(), task.getUpdatedAt(), safe(task.getErrorMessage()), result.result()), result.message());
    }

    private TaskLookup videoTask(String projectId, String id) {
        VideoTask task = videos.findTaskById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "原视频任务不存在"));
        resources.requireScriptOwner(projectId, resources.requireVideoShot(task).getScriptId());
        ResultLookup result = completedResult(projectId, task.getStatus(), "VIDEO", id);
        return new TaskLookup(new WorkflowTaskDetailView(
                "VIDEO", id, videoProvider(task.getModel()), safe(task.getModel()), task.getStatus(), safe(task.getPredictionId()),
                task.getCreatedAt(), task.getUpdatedAt(), safe(task.getErrorMessage()), result.result()), result.message());
    }

    private TaskLookup renderTask(String projectId, String id) {
        RenderTask task = renders.findRenderById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "原成片任务不存在"));
        resources.requireScriptOwner(projectId, task.getScriptId());
        ResultLookup result = completedResult(projectId, task.getStatus(), "RENDER", id);
        return new TaskLookup(new WorkflowTaskDetailView(
                "RENDER", id, "本机合成", null, task.getStatus(), null,
                task.getCreatedAt(), task.getUpdatedAt(), safe(task.getErrorMessage()), result.result()), result.message());
    }

    private ResultLookup completedResult(String projectId, String status, String type, String id) {
        if (!"SUCCEEDED".equals(status)) {
            return new ResultLookup(null, null);
        }
        if (id == null) {
            return new ResultLookup(null, "原任务标记成功，但未关联可用的托管结果");
        }
        return validateResult(projectId, WorkflowExecutionResources.result(type, id));
    }

    private ResultLookup historicalResult(WorkflowExecution execution, WorkflowNodeExecution node) {
        try {
            return validateResult(execution.getProjectId(),
                    WorkflowExecutionResources.result(node.getOutputType(), node.getOutputId()));
        } catch (IllegalArgumentException exception) {
            return new ResultLookup(null, "历史结果引用不可用");
        }
    }

    private ResultLookup validateResult(String projectId, WorkflowResultView candidate) {
        if (candidate == null) {
            return new ResultLookup(null, null);
        }
        try {
            return new ResultLookup(resources.requireResult(projectId, candidate), null);
        } catch (ResponseStatusException | IllegalArgumentException exception) {
            return new ResultLookup(null, "历史或原任务的托管结果已不可用，请核对项目素材");
        }
    }

    private String closureBlockedReason(WorkflowNodeExecution node, WorkflowTaskDetailView task) {
        if (!"NEEDS_REVIEW".equals(node.getStatus()) || task == null
                || !"IMAGE".equals(task.type()) || !ImageProviders.isDirect(task.provider())) {
            return "当前节点没有可手动结束的图片待核对记录";
        }
        if (!"SUBMITTING".equals(task.status()) || task.updatedAt() == null) {
            return "原任务状态已变化，请刷新状态后核对";
        }
        return images.isSubmitting(task.id()) ? "原图片请求仍在生成，请等待完成后刷新状态" : null;
    }

    private String safe(String message) {
        return TaskErrorMessages.sanitize(message, environment);
    }

    private ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    private record TaskLookup(WorkflowTaskDetailView task, String message) {
    }

    private record ResultLookup(WorkflowResultView result, String message) {
    }
}
