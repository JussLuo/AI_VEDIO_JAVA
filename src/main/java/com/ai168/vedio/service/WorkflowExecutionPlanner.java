package com.ai168.vedio.service;

import com.ai168.vedio.dto.CreateWorkflowExecutionRequest;
import com.ai168.vedio.dto.WorkflowEdgeRequest;
import com.ai168.vedio.dto.WorkflowExecutionPlan;
import com.ai168.vedio.dto.WorkflowExecutionPreview;
import com.ai168.vedio.dto.WorkflowExecutionStepView;
import com.ai168.vedio.dto.WorkflowInputReference;
import com.ai168.vedio.dto.WorkflowNodeInputSnapshot;
import com.ai168.vedio.dto.WorkflowNodeView;
import com.ai168.vedio.dto.WorkflowResultView;
import com.ai168.vedio.dto.WorkflowShotInput;
import com.ai168.vedio.dto.WorkflowView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** 只规划明确选择的生成子图，文本节点只提供已有上下文。 */
@Component
public class WorkflowExecutionPlanner {
    private static final Pattern SAFE_KEY = Pattern.compile("[A-Za-z0-9_-]{1,80}");
    private static final Set<String> GENERATED = Set.of("IMAGE", "VIDEO", "RENDER");
    private static final Set<String> TEXT = Set.of("BRIEF", "CHARACTER", "STORY", "BACKGROUND", "ART_STYLE");
    private final WorkflowExecutionResources resources;
    private final WorkflowPromptComposer composer;
    private final WorkflowExecutionParameters parameters;

    public WorkflowExecutionPlanner(WorkflowExecutionResources resources, WorkflowPromptComposer composer, WorkflowExecutionParameters parameters) {
        this.resources = resources;
        this.composer = composer;
        this.parameters = parameters;
    }

    public void validateRequest(CreateWorkflowExecutionRequest request, boolean creating) {
        if (request == null || request.expectedRevision() == null || request.expectedRevision() < 1) {
            throw invalid("必须提供有效的工作流版本条件");
        }
        if (request.nodeKeys() == null || request.nodeKeys().isEmpty() || request.nodeKeys().size() > 500
                || request.includeDependencies() == null) {
            throw invalid("必须选择 1 到 500 个生成节点，并指定是否包含依赖");
        }
        Set<String> keys = new HashSet<>();
        for (String key : request.nodeKeys()) {
            if (key == null || !SAFE_KEY.matcher(key).matches() || !keys.add(key)) {
                throw invalid("节点选择必须使用有效且不重复的逻辑键");
            }
        }
        if ((creating && request.requestId() == null)
                || (request.requestId() != null && !SAFE_KEY.matcher(request.requestId()).matches())) {
            throw invalid("创建执行时必须提供 1 到 80 字符的安全请求标识");
        }
        if (request.promptOverrides().size() > 500) {
            throw invalid("一次执行最多编辑 500 个节点的完整提示词");
        }
        for (Map.Entry<String, String> override : request.promptOverrides().entrySet()) {
            if (override.getKey() == null || !SAFE_KEY.matcher(override.getKey()).matches()
                    || override.getValue() == null) {
                throw invalid("提示词覆盖必须使用有效的节点逻辑键和字符串全文");
            }
        }
    }

    public WorkflowExecutionPlan plan(WorkflowView workflow, CreateWorkflowExecutionRequest request) {
        WorkflowSnapshotGraph graph = new WorkflowSnapshotGraph(workflow);
        Planning planning = new Planning(workflow, graph, request.promptOverrides());
        for (String key : request.nodeKeys()) {
            WorkflowNodeView node = graph.node(key);
            if (node == null || !GENERATED.contains(node.type())) {
                throw invalid("所选节点不存在或不是图片、视频、成片生成节点：" + key);
            }
            planning.selected.add(key);
            if (request.includeDependencies() && planning.result(node).value() == null) {
                planning.addDependencies(key);
            }
        }
        planning.validatePromptOverrides();
        List<WorkflowExecutionStepView> steps = new ArrayList<>();
        List<WorkflowNodeInputSnapshot> snapshots = new ArrayList<>();
        List<String> blocked = new ArrayList<>();
        Map<String, String> stepFailures = new HashMap<>();
        for (WorkflowNodeView node : graph.ordered()) {
            if (!planning.selected.contains(node.id())) {
                continue;
            }
            PlannedStep step = planning.step(node, stepFailures);
            steps.add(step.preview());
            snapshots.add(step.snapshot());
            if (step.preview().blockedReason() != null) {
                blocked.add(node.id() + "：" + step.preview().blockedReason());
                stepFailures.put(node.id(), step.preview().blockedReason());
            }
        }
        WorkflowExecutionPreview preview = new WorkflowExecutionPreview(
                workflow.id(), workflow.revision(), List.copyOf(steps),
                paidCount(steps, "IMAGE"), paidCount(steps, "VIDEO"), paidCount(steps, "RENDER"), List.copyOf(blocked));
        return new WorkflowExecutionPlan(preview, List.copyOf(snapshots));
    }

    private int paidCount(List<WorkflowExecutionStepView> steps, String type) {
        return (int) steps.stream().filter(step -> type.equals(step.type()) && !step.reusable()).count();
    }

    private ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    /** 每次规划独享的缓存，避免重复验证同一来源和污染下一次预览。 */
    private final class Planning {
        private final WorkflowView workflow;
        private final WorkflowSnapshotGraph graph;
        private final Map<String, String> promptOverrides;
        private final Set<String> selected = new LinkedHashSet<>();
        private final Map<String, Reuse> reused = new HashMap<>();
        private final Set<String> expanded = new HashSet<>();

        private Planning(WorkflowView workflow, WorkflowSnapshotGraph graph, Map<String, String> promptOverrides) {
            this.workflow = workflow;
            this.graph = graph;
            this.promptOverrides = promptOverrides;
        }

        /** 仅允许编辑本次计划中实际需要生成的图片和视频。 */
        private void validatePromptOverrides() {
            for (String key : promptOverrides.keySet()) {
                WorkflowNodeView node = graph.node(key);
                if (node == null || !selected.contains(key)
                        || !("IMAGE".equals(node.type()) || "VIDEO".equals(node.type()))) {
                    throw invalid("提示词覆盖节点不属于本次图片或视频生成计划：" + key);
                }
                if (result(node).value() != null) {
                    throw invalid("提示词覆盖节点已复用成功结果，请重新预览：" + key);
                }
            }
        }

        private Reuse result(WorkflowNodeView node) {
            return reused.computeIfAbsent(node.id(), ignored -> lookupResult(node));
        }

        private Reuse lookupResult(WorkflowNodeView node) {
            try {
                if ("IMAGE".equals(node.type()) && node.config().get("assetId") instanceof String assetId) {
                    return new Reuse(resources.requireImage(workflow.projectId(), assetId), null);
                }
                if (!Boolean.TRUE.equals(node.stale()) && "SUCCEEDED".equals(node.status()) && node.result() != null) {
                    if (!node.type().equals(node.result().type())) {
                        return new Reuse(null, "历史输出类型与节点不匹配");
                    }
                    return new Reuse(resources.requireResult(workflow.projectId(), node.result()), null);
                }
                return new Reuse(null, null);
            } catch (ResponseStatusException exception) {
                return new Reuse(null, exception.getReason() == null ? "来源资源不可用" : exception.getReason());
            }
        }

        private void addDependencies(String key) {
            if (!expanded.add(key)) {
                return;
            }
            for (WorkflowEdgeRequest edge : graph.incoming(key)) {
                WorkflowNodeView source = graph.node(edge.source());
                if (GENERATED.contains(source.type())) {
                    if (result(source).value() == null && selected.add(source.id())) {
                        addDependencies(source.id());
                    }
                } else {
                    addDependencies(source.id());
                }
            }
        }

        private PlannedStep step(WorkflowNodeView node, Map<String, String> stepFailures) {
            Reuse reuse = result(node);
            List<String> reasons = new ArrayList<>();
            addReason(reasons, reuse.error());
            List<WorkflowInputReference> inputs = new ArrayList<>();
            List<String> dependencies = new ArrayList<>();
            WorkflowShotInput shot = null;
            String prompt = "";
            int promptMinLength = 0;
            int promptMaxLength = 0;
            if (reuse.value() == null) {
                collectInputs(node, inputs, dependencies, reasons);
                if (!"RENDER".equals(node.type())) {
                    shot = shotInput(node, reasons);
                    validateContext(node, reasons);
                    prompt = promptOverrides.containsKey(node.id())
                            ? promptOverrides.get(node.id()) : composer.compose(graph, node);
                    promptMinLength = parameters.promptMinimum(node);
                    promptMaxLength = parameters.promptLimit(node);
                    if (prompt.isBlank()) {
                        reasons.add("最终提示词不能为空");
                    } else if (prompt.length() > promptMaxLength) {
                        reasons.add("最终提示词共 " + prompt.length() + " 字符，超过 " + promptMaxLength + " 字符上限");
                    } else if (prompt.length() < promptMinLength) {
                        reasons.add("最终提示词共 " + prompt.length() + " 字符，不能少于 " + promptMinLength + " 字符");
                    }
                } else {
                    validateRender(node, inputs, reasons);
                }
                for (String dependency : dependencies) {
                    if (stepFailures.containsKey(dependency)) {
                        reasons.add("依赖 " + dependency + " 已被阻断");
                    }
                }
            }
            Map<String, Object> config = parameters.normalize(node, shot, inputs);
            if (reuse.value() == null) {
                addReason(reasons, parameters.validate(node, config, inputs));
                String imageProvider = (String) config.get("provider");
                if ("IMAGE".equals(node.type()) && !resources.imageConfigured(imageProvider)) {
                    addReason(reasons, resources.imageConfigurationMessage(imageProvider));
                }
            }
            String model = switch (node.type()) {
                case "IMAGE" -> (String) config.get("model");
                case "VIDEO" -> (String) config.get("model");
                default -> "FFmpeg";
            };
            String blocked = reasons.isEmpty() ? null : String.join("；", new LinkedHashSet<>(reasons));
            WorkflowExecutionStepView preview = new WorkflowExecutionStepView(
                    node.id(), node.title(), node.type(), model, summary(node, reuse.value()),
                    reuse.value() != null, blocked, List.copyOf(dependencies), prompt, List.copyOf(inputs), config,
                    prompt.length(), promptMinLength, promptMaxLength);
            WorkflowNodeInputSnapshot snapshot = new WorkflowNodeInputSnapshot(
                    node.id(), node.type(), node.title(), node.revision(), model, prompt, config,
                    shot, List.copyOf(inputs), List.copyOf(dependencies), reuse.value());
            return new PlannedStep(preview, snapshot);
        }

        private void collectInputs(
                WorkflowNodeView node,
                List<WorkflowInputReference> inputs,
                List<String> dependencies,
                List<String> reasons) {
            Set<String> dependencyKeys = new LinkedHashSet<>();
            for (WorkflowEdgeRequest edge : graph.incoming(node.id())) {
                if ("context".equals(edge.targetHandle())) {
                    continue;
                }
                WorkflowNodeView source = graph.node(edge.source());
                Reuse reuse = result(source);
                inputs.add(new WorkflowInputReference(source.id(), edge.targetHandle(), reuse.value()));
                if (reuse.error() != null) {
                    reasons.add("来源 " + source.id() + "：" + reuse.error());
                } else if (reuse.value() == null) {
                    if (selected.contains(source.id())) {
                        dependencyKeys.add(source.id());
                    } else {
                        reasons.add("来源 " + source.id() + " 尚无可用成功结果，请包含依赖或先执行来源");
                    }
                }
            }
            if ("IMAGE".equals(node.type()) && node.config().get("referenceAssetIds") instanceof List<?> ids) {
                for (Object value : ids) {
                    String id = (String) value;
                    try {
                        WorkflowResultView result = resources.requireImage(workflow.projectId(), id);
                        inputs.add(new WorkflowInputReference("asset_" + id, "referenceImage", result));
                    } catch (ResponseStatusException exception) {
                        reasons.add("参考图 " + id + " 不属于同项目有效托管图片");
                    }
                }
            }
            dependencies.addAll(dependencyKeys);
        }

        private WorkflowShotInput shotInput(WorkflowNodeView node, List<String> reasons) {
            List<WorkflowNodeView> shots = graph.contextShots(node.id());
            if ("IMAGE".equals(node.type()) && shots.isEmpty()) {
                return null;
            }
            if (shots.size() != 1) {
                reasons.add("IMAGE".equals(node.type())
                        ? "图片最多通过 context 关联一个当前 SHOT 分镜"
                        : "视频必须通过 context 关联恰好一个当前 SHOT 分镜");
                return null;
            }
            WorkflowNodeView shot = shots.getFirst();
            Map<String, Object> config = shot.config();
            if (!(config.get("shotNumber") instanceof Number number)
                    || !(config.get("durationSeconds") instanceof Number duration)
                    || !(config.get("visualDescription") instanceof String visual) || visual.isBlank()
                    || !(config.get("videoPrompt") instanceof String video) || video.isBlank()) {
                reasons.add("分镜 " + shot.id() + " 缺少编号、时长、画面描述或视频提示词");
                return null;
            }
            return new WorkflowShotInput(shot.id(), number.intValue(), visual, video, duration.intValue());
        }

        private void validateContext(WorkflowNodeView node, List<String> reasons) {
            for (WorkflowNodeView source : graph.contextAncestors(node.id())) {
                if (TEXT.contains(source.type()) && source.content().isBlank()) {
                    reasons.add("必需文本节点 " + source.id() + " 内容为空，请由用户或 Codex 补齐");
                }
            }
        }

        private void validateRender(WorkflowNodeView node, List<WorkflowInputReference> inputs, List<String> reasons) {
            if (inputs.isEmpty() || inputs.size() > 100) {
                reasons.add("成片必须选择 1 到 100 个分镜视频");
            }
            Set<Integer> numbers = new HashSet<>();
            for (WorkflowInputReference input : inputs) {
                WorkflowNodeView source = graph.node(input.sourceKey());
                WorkflowShotInput shot = shotInput(source, reasons);
                if (shot != null && !numbers.add(shot.shotNumber())) {
                    reasons.add("成片不能重复选择同一分镜的视频");
                }
            }
        }

        private String summary(WorkflowNodeView node, WorkflowResultView reuse) {
            if (reuse != null) {
                return "复用同项目已托管的成功结果";
            }
            return switch (node.type()) {
                case "IMAGE" -> graph.contextShots(node.id()).isEmpty()
                        ? "生成项目级参考图并保存托管原图" : "生成分镜图片并保存托管原图";
                case "VIDEO" -> "按照分镜及输入参考生成视频";
                default -> "按照分镜编号合成所选成功视频";
            };
        }

        private void addReason(List<String> reasons, String message) {
            if (message != null) {
                reasons.add(message);
            }
        }
    }

    private record Reuse(WorkflowResultView value, String error) {
    }

    private record PlannedStep(WorkflowExecutionStepView preview, WorkflowNodeInputSnapshot snapshot) {
    }
}
