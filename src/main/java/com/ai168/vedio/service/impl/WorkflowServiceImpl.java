package com.ai168.vedio.service.impl;

import com.ai168.vedio.dto.CreateWorkflowRequest;
import com.ai168.vedio.dto.SaveWorkflowRequest;
import com.ai168.vedio.dto.WorkflowEdgeRequest;
import com.ai168.vedio.dto.WorkflowExportFile;
import com.ai168.vedio.dto.WorkflowExportView;
import com.ai168.vedio.dto.WorkflowNodeRequest;
import com.ai168.vedio.dto.WorkflowNodeView;
import com.ai168.vedio.dto.WorkflowPosition;
import com.ai168.vedio.dto.WorkflowResultView;
import com.ai168.vedio.dto.WorkflowView;
import com.ai168.vedio.dto.WorkflowViewport;
import com.ai168.vedio.entity.Workflow;
import com.ai168.vedio.entity.WorkflowEdge;
import com.ai168.vedio.entity.WorkflowNode;
import com.ai168.vedio.mapper.ProjectMapper;
import com.ai168.vedio.mapper.WorkflowEdgeMapper;
import com.ai168.vedio.mapper.WorkflowMapper;
import com.ai168.vedio.mapper.WorkflowNodeMapper;
import com.ai168.vedio.service.WorkflowGraphValidator;
import com.ai168.vedio.service.WorkflowService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** 工作流持久化服务实现。 */
@Service
public class WorkflowServiceImpl implements WorkflowService {
    private static final TypeReference<Map<String, Object>> CONFIG_TYPE = new TypeReference<>() {
    };
    private static final List<String> NODE_ORDER = List.of(
            "BRIEF", "CHARACTER", "STORY", "BACKGROUND", "ART_STYLE", "SHOT", "IMAGE", "VIDEO", "RENDER");
    private static final Map<String, String> NODE_LABELS = Map.of(
            "BRIEF", "需求", "CHARACTER", "人物", "STORY", "剧情", "BACKGROUND", "背景",
            "ART_STYLE", "美术风格", "SHOT", "分镜", "IMAGE", "图片", "VIDEO", "视频", "RENDER", "成片");
    private static final Map<String, String> CONFIG_LABELS = Map.ofEntries(
            Map.entry("shotNumber", "分镜编号"), Map.entry("visualDescription", "画面描述"),
            Map.entry("videoPrompt", "视频提示词"), Map.entry("durationSeconds", "时长（秒）"),
            Map.entry("resolution", "分辨率"), Map.entry("aspectRatio", "画幅"),
            Map.entry("outputFormat", "图片格式"), Map.entry("assetId", "素材标识"),
            Map.entry("referenceAssetIds", "参考图标识"), Map.entry("model", "视频模型"),
            Map.entry("generateAudio", "生成音频"), Map.entry("seed", "随机种子"));
    private static final Map<String, String> PORT_LABELS = Map.of(
            "context", "上下文", "image", "图片", "video", "视频",
            "referenceImage", "参考图", "firstFrame", "首帧", "lastFrame", "尾帧");

    private final WorkflowMapper workflowMapper;
    private final ProjectMapper projectMapper;
    private final WorkflowNodeMapper nodeMapper;
    private final WorkflowEdgeMapper edgeMapper;
    private final WorkflowGraphValidator validator;
    private final ObjectMapper objectMapper;

    public WorkflowServiceImpl(
            WorkflowMapper workflowMapper,
            ProjectMapper projectMapper,
            WorkflowNodeMapper nodeMapper,
            WorkflowEdgeMapper edgeMapper,
            WorkflowGraphValidator validator,
            ObjectMapper objectMapper) {
        this.workflowMapper = workflowMapper;
        this.projectMapper = projectMapper;
        this.nodeMapper = nodeMapper;
        this.edgeMapper = edgeMapper;
        this.validator = validator;
        this.objectMapper = objectMapper;
    }

    @Override
    @Transactional
    public WorkflowView createWorkflow(String projectId, CreateWorkflowRequest request) {
        requireProject(projectId);
        Instant now = Instant.now();
        Workflow workflow = new Workflow();
        workflow.setId(UUID.randomUUID().toString());
        workflow.setProjectId(projectId);
        workflow.setName(request.name().trim());
        workflow.setSchemaVersion(1);
        workflow.setRevision(1L);
        workflow.setViewportX(0.0);
        workflow.setViewportY(0.0);
        workflow.setViewportZoom(1.0);
        workflow.setCreatedAt(now);
        workflow.setUpdatedAt(now);
        workflowMapper.insert(workflow);
        return toView(workflow);
    }

    @Override
    @Transactional(readOnly = true)
    public WorkflowView getWorkflow(String id) {
        return toView(requireWorkflow(id));
    }

    @Override
    @Transactional(readOnly = true)
    public List<WorkflowView> listWorkflows(String projectId) {
        requireProject(projectId);
        return workflowMapper.selectByProjectId(projectId).stream()
                .map(this::toView)
                .toList();
    }

    @Override
    @Transactional
    public WorkflowView saveWorkflow(String id, SaveWorkflowRequest request) {
        Workflow workflow = requireWorkflowForUpdate(id);
        SaveWorkflowRequest graph = validator.validateAndNormalize(request);
        return persistGraph(workflow, graph);
    }

    @Override
    @Transactional
    public WorkflowView importWorkflow(String id, SaveWorkflowRequest request) {
        Workflow workflow = requireWorkflowForUpdate(id);
        SaveWorkflowRequest imported = validator.validateImport(request);
        SaveWorkflowRequest merged = mergeGraph(toLockedView(workflow), imported);
        return persistGraph(workflow, validator.validateAndNormalize(merged));
    }

    @Override
    @Transactional(readOnly = true)
    public WorkflowExportFile exportWorkflow(String id, String format) {
        if (!"json".equals(format) && !"markdown".equals(format)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "导出格式仅支持 json 或 markdown");
        }
        WorkflowView workflow = toView(requireWorkflow(id));
        WorkflowExportView exported = toExportView(workflow);
        if ("json".equals(format)) {
            try {
                return new WorkflowExportFile(
                        "workflow-" + workflow.id() + ".json", "application/json",
                        objectMapper.writeValueAsBytes(exported));
            } catch (JsonProcessingException exception) {
                throw new IllegalStateException("工作流 JSON 导出失败", exception);
            }
        }
        return new WorkflowExportFile(
                "workflow-" + workflow.id() + ".md", "text/markdown;charset=UTF-8",
                toMarkdown(exported).getBytes(StandardCharsets.UTF_8));
    }

    private WorkflowView persistGraph(Workflow workflow, SaveWorkflowRequest graph) {
        Instant now = Instant.now();
        workflow.setName(graph.name().trim());
        workflow.setSchemaVersion(graph.schemaVersion());
        workflow.setViewportX(graph.viewport().x());
        workflow.setViewportY(graph.viewport().y());
        workflow.setViewportZoom(graph.viewport().zoom());
        workflow.setUpdatedAt(now);
        if (workflowMapper.updateWithRevision(workflow, graph.expectedRevision()) != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "工作流版本冲突，请重新读取后保存");
        }
        workflow.setRevision(graph.expectedRevision() + 1);
        writeNodes(workflow.getId(), graph, now);
        writeEdges(workflow.getId(), graph.edges(), now);
        return toView(workflow);
    }

    private SaveWorkflowRequest mergeGraph(WorkflowView existing, SaveWorkflowRequest imported) {
        Map<String, WorkflowNodeRequest> nodes = new LinkedHashMap<>();
        for (WorkflowNodeView node : existing.nodes()) {
            nodes.put(node.id(), toNodeRequest(node));
        }
        for (WorkflowNodeRequest node : imported.nodes()) {
            WorkflowNodeRequest previous = nodes.get(node.id());
            nodes.put(node.id(), new WorkflowNodeRequest(
                    node.id(), node.type(), node.title(), node.content(),
                    previous == null ? node.position() : previous.position(), node.config()));
        }
        Map<String, WorkflowEdgeRequest> edges = new LinkedHashMap<>();
        for (WorkflowEdgeRequest edge : existing.edges()) {
            edges.put(edge.id(), edge);
        }
        for (WorkflowEdgeRequest edge : imported.edges()) {
            edges.put(edge.id(), edge);
        }
        return new SaveWorkflowRequest(
                imported.expectedRevision(), imported.schemaVersion(), imported.name(), imported.viewport(),
                List.copyOf(nodes.values()), List.copyOf(edges.values()));
    }

    private void writeNodes(String workflowId, SaveWorkflowRequest graph, Instant now) {
        Map<String, WorkflowNode> existing = nodeMapper.selectAllByWorkflowIdForUpdate(workflowId).stream()
                .collect(Collectors.toMap(WorkflowNode::getNodeKey, node -> node));
        Set<String> invalidated = staleKeys(graph, existing, edgeMapper.selectByWorkflowId(workflowId));
        nodeMapper.softDeleteByWorkflowId(workflowId);
        List<WorkflowNodeRequest> requests = graph.nodes();
        for (int index = 0; index < requests.size(); index++) {
            WorkflowNodeRequest request = requests.get(index);
            WorkflowNode node = existing.get(request.id());
            boolean created = node == null;
            if (created) {
                node = new WorkflowNode();
                node.setId(UUID.randomUUID().toString());
                node.setWorkflowId(workflowId);
                node.setNodeKey(request.id());
                node.setRevision(1L);
                node.setStale(false);
                node.setCreatedAt(now);
                node.setStatus(draftStatus(request));
            } else if (invalidated.contains(request.id())) {
                node.setRevision(node.getRevision() + 1);
                node.setStale(true);
                node.setStatus(draftStatus(request));
            }
            node.setType(request.type());
            node.setTitle(request.title());
            node.setContent(request.content());
            node.setPositionX(request.position().x());
            node.setPositionY(request.position().y());
            node.setConfigJson(writeConfig(request.config()));
            node.setDeleted(false);
            node.setSortOrder(index);
            node.setUpdatedAt(now);
            if (created) {
                nodeMapper.insert(node);
            } else {
                nodeMapper.update(node);
            }
        }
    }

    private Set<String> staleKeys(SaveWorkflowRequest graph, Map<String, WorkflowNode> nodes, List<WorkflowEdge> edges) {
        Map<String, Set<WorkflowEdgeRequest>> oldInputs = incomingEdges(edges.stream()
                .map(this::toEdgeRequest)
                .toList());
        Map<String, Set<WorkflowEdgeRequest>> newInputs = incomingEdges(graph.edges());
        Set<String> invalidated = new HashSet<>();
        for (WorkflowNodeRequest node : graph.nodes()) {
            WorkflowNode old = nodes.get(node.id());
            boolean edgesChanged = !oldInputs.getOrDefault(node.id(), Set.of())
                    .equals(newInputs.getOrDefault(node.id(), Set.of()));
            if (old != null && (Boolean.TRUE.equals(old.getDeleted()) || !sameInputs(old, node) || edgesChanged)) {
                invalidated.add(node.id());
            }
        }
        Map<String, List<String>> outgoing = new HashMap<>();
        for (WorkflowEdgeRequest edge : graph.edges()) {
            outgoing.computeIfAbsent(edge.source(), key -> new ArrayList<>()).add(edge.target());
        }
        ArrayDeque<String> pending = new ArrayDeque<>(invalidated);
        while (!pending.isEmpty()) {
            String source = pending.removeFirst();
            for (String target : outgoing.getOrDefault(source, List.of())) {
                if (invalidated.add(target)) {
                    pending.addLast(target);
                }
            }
        }
        return invalidated;
    }

    private Map<String, Set<WorkflowEdgeRequest>> incomingEdges(List<WorkflowEdgeRequest> edges) {
        Map<String, Set<WorkflowEdgeRequest>> incoming = new HashMap<>();
        for (WorkflowEdgeRequest edge : edges) {
            incoming.computeIfAbsent(edge.target(), key -> new HashSet<>()).add(edge);
        }
        return incoming;
    }

    private boolean sameInputs(WorkflowNode old, WorkflowNodeRequest node) {
        return Objects.equals(old.getType(), node.type())
                && Objects.equals(old.getTitle(), node.title())
                && Objects.equals(old.getContent(), node.content())
                && readConfig(old.getConfigJson()).equals(readConfig(writeConfig(node.config())));
    }

    private String draftStatus(WorkflowNodeRequest node) {
        if (!node.content().isBlank()) {
            return "READY";
        }
        if ("SHOT".equals(node.type()) && node.config().get("shotNumber") != null
                && node.config().get("durationSeconds") != null
                && node.config().get("visualDescription") instanceof String visual && !visual.isBlank()
                && node.config().get("videoPrompt") instanceof String prompt && !prompt.isBlank()) {
            return "READY";
        }
        return "DRAFT";
    }

    private void writeEdges(String workflowId, List<WorkflowEdgeRequest> requests, Instant now) {
        Map<String, WorkflowEdge> existing = edgeMapper.selectAllByWorkflowId(workflowId).stream()
                .collect(Collectors.toMap(WorkflowEdge::getEdgeKey, edge -> edge));
        edgeMapper.softDeleteByWorkflowId(workflowId);
        for (int index = 0; index < requests.size(); index++) {
            WorkflowEdgeRequest request = requests.get(index);
            WorkflowEdge edge = existing.get(request.id());
            boolean created = edge == null;
            if (created) {
                edge = new WorkflowEdge();
                edge.setId(UUID.randomUUID().toString());
                edge.setWorkflowId(workflowId);
                edge.setEdgeKey(request.id());
                edge.setCreatedAt(now);
            }
            edge.setSourceKey(request.source());
            edge.setTargetKey(request.target());
            edge.setSourceHandle(request.sourceHandle());
            edge.setTargetHandle(request.targetHandle());
            edge.setDeleted(false);
            edge.setSortOrder(index);
            edge.setUpdatedAt(now);
            if (created) {
                edgeMapper.insert(edge);
            } else {
                edgeMapper.update(edge);
            }
        }
    }

    private void requireProject(String projectId) {
        if (projectMapper.selectById(projectId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "项目不存在");
        }
    }

    private WorkflowView toView(Workflow workflow) {
        return toView(workflow, nodeMapper.selectByWorkflowId(workflow.getId()));
    }

    private WorkflowView toLockedView(Workflow workflow) {
        List<WorkflowNode> current = nodeMapper.selectAllByWorkflowIdForUpdate(workflow.getId()).stream()
                .filter(node -> Boolean.FALSE.equals(node.getDeleted()))
                .toList();
        return toView(workflow, current);
    }

    private WorkflowView toView(Workflow workflow, List<WorkflowNode> currentNodes) {
        List<WorkflowNodeView> nodes = currentNodes.stream()
                .map(this::toNodeView)
                .toList();
        List<WorkflowEdgeRequest> edges = edgeMapper.selectByWorkflowId(workflow.getId()).stream()
                .map(this::toEdgeRequest)
                .toList();
        return new WorkflowView(
                workflow.getSchemaVersion(), workflow.getId(), workflow.getProjectId(),
                workflow.getName(), workflow.getRevision(), workflow.getUpdatedAt(),
                new WorkflowViewport(workflow.getViewportX(), workflow.getViewportY(), workflow.getViewportZoom()),
                nodes, edges);
    }

    private Workflow requireWorkflow(String id) {
        return workflowMapper.selectById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "工作流不存在"));
    }

    private Workflow requireWorkflowForUpdate(String id) {
        return workflowMapper.selectByIdForUpdate(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "工作流不存在"));
    }

    private WorkflowNodeView toNodeView(WorkflowNode node) {
        return new WorkflowNodeView(
                node.getNodeKey(), node.getType(), node.getTitle(), node.getContent(),
                new WorkflowPosition(node.getPositionX(), node.getPositionY()), readConfig(node.getConfigJson()),
                node.getRevision(), node.getStale(), node.getStatus(), toResultView(node));
    }

    private WorkflowResultView toResultView(WorkflowNode node) {
        if (node.getOutputType() == null || node.getOutputId() == null) {
            return null;
        }
        String prefix = switch (node.getOutputType()) {
            case "IMAGE" -> "/api/assets/";
            case "VIDEO" -> "/api/video-tasks/";
            case "RENDER" -> "/api/renders/";
            default -> null;
        };
        return prefix == null ? null : new WorkflowResultView(
                node.getOutputType(), node.getOutputId(), prefix + node.getOutputId() + "/content");
    }

    private WorkflowEdgeRequest toEdgeRequest(WorkflowEdge edge) {
        return new WorkflowEdgeRequest(
                edge.getEdgeKey(), edge.getSourceKey(), edge.getTargetKey(),
                edge.getSourceHandle(), edge.getTargetHandle());
    }

    private WorkflowNodeRequest toNodeRequest(WorkflowNodeView node) {
        return new WorkflowNodeRequest(
                node.id(), node.type(), node.title(), node.content(), node.position(), node.config());
    }

    private WorkflowExportView toExportView(WorkflowView workflow) {
        return new WorkflowExportView(
                workflow.schemaVersion(), workflow.name(), workflow.viewport(),
                workflow.nodes().stream().map(this::toNodeRequest).toList(), workflow.edges());
    }

    private String toMarkdown(WorkflowExportView workflow) {
        StringBuilder markdown = new StringBuilder();
        markdown.append("# ").append(singleLine(workflow.name())).append("\n\n");
        for (String type : NODE_ORDER) {
            markdown.append("## ").append(NODE_LABELS.get(type)).append("\n\n");
            List<WorkflowNodeRequest> grouped = workflow.nodes().stream()
                    .filter(node -> type.equals(node.type()))
                    .toList();
            if (grouped.isEmpty()) {
                markdown.append("暂无节点。\n\n");
            }
            for (WorkflowNodeRequest node : grouped) {
                String title = node.title().isBlank() ? NODE_LABELS.get(type) : node.title();
                markdown.append("### ").append(singleLine(title))
                        .append("（").append(node.id()).append("）\n\n");
                if (!node.content().isBlank()) {
                    markdown.append(node.content()).append("\n\n");
                }
                appendMarkdownConfig(markdown, node.config());
            }
        }
        markdown.append("## 连线\n\n");
        for (WorkflowEdgeRequest edge : workflow.edges()) {
            markdown.append("- `").append(edge.source()).append("` → `").append(edge.target()).append("`（")
                    .append(PORT_LABELS.get(edge.sourceHandle())).append(" → ")
                    .append(PORT_LABELS.get(edge.targetHandle())).append("）\n");
        }
        return markdown.toString();
    }

    private void appendMarkdownConfig(StringBuilder markdown, Map<String, Object> config) {
        for (Map.Entry<String, Object> field : config.entrySet()) {
            Object value = field.getValue();
            String text = value instanceof Boolean flag ? (flag ? "是" : "否") : String.valueOf(value);
            markdown.append("- ").append(CONFIG_LABELS.get(field.getKey())).append("：")
                    .append(text.replace("\r", "").replace("\n", "\n  ")).append("\n");
        }
        if (!config.isEmpty()) {
            markdown.append("\n");
        }
    }

    private String singleLine(String text) {
        return text.replace('\r', ' ').replace('\n', ' ');
    }

    private String writeConfig(Map<String, Object> config) {
        try {
            return objectMapper.writeValueAsString(config);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("节点配置不能保存为 JSON", exception);
        }
    }

    private Map<String, Object> readConfig(String json) {
        try {
            return objectMapper.readValue(json, CONFIG_TYPE);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("节点配置不能解析为 JSON", exception);
        }
    }
}
