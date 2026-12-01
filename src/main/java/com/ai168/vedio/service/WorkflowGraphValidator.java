package com.ai168.vedio.service;

import com.ai168.vedio.dto.SaveWorkflowRequest;
import com.ai168.vedio.dto.WorkflowEdgeRequest;
import com.ai168.vedio.dto.WorkflowNodeRequest;
import com.ai168.vedio.dto.WorkflowViewport;
import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** 工作流图校验与规范化入口。 */
@Component
public class WorkflowGraphValidator {
    private static final Pattern LOGICAL_KEY = Pattern.compile("[A-Za-z0-9_-]{1,80}");
    private static final Set<String> NODE_TYPES = Set.of(
            "BRIEF", "CHARACTER", "STORY", "BACKGROUND", "ART_STYLE", "SHOT", "IMAGE", "VIDEO", "RENDER");
    private static final Set<String> SHOT_FIELDS = Set.of(
            "shotNumber", "visualDescription", "videoPrompt", "durationSeconds");
    private static final Set<String> IMAGE_FIELDS = Set.of(
            "resolution", "aspectRatio", "outputFormat", "assetId", "referenceAssetIds", "provider", "model");
    private static final Set<String> IMAGE_PROVIDERS = ImageProviders.SUPPORTED;
    private static final Set<String> VIDEO_FIELDS = Set.of(
            "model", "durationSeconds", "resolution", "aspectRatio", "generateAudio", "seed");
    private static final Set<String> IMAGE_RESOLUTIONS = Set.of("1K", "2K", "4K");
    private static final Set<String> IMAGE_RATIOS = Set.of(
            "match_input_image", "1:1", "2:3", "3:2", "3:4", "4:3",
            "4:5", "5:4", "9:16", "16:9", "21:9");
    private static final Set<String> VIDEO_RESOLUTIONS = VideoModelCatalog.allResolutions();
    private static final Set<String> VIDEO_RATIOS = Set.of(
            "16:9", "4:3", "1:1", "3:4", "9:16", "21:9", "9:21", "adaptive");
    private static final Set<String> IMAGE_FORMATS = Set.of("jpg", "png");
    private static final Set<String> VIDEO_MODELS = VideoModelCatalog.modelIds();
    private static final Set<String> SOURCE_PORTS = Set.of("context", "image", "video");
    private static final Set<String> TARGET_PORTS = Set.of(
            "context", "referenceImage", "firstFrame", "lastFrame", "video");

    /** 校验完整图，规范化草稿字段及缺省端口。 */
    public SaveWorkflowRequest validateAndNormalize(SaveWorkflowRequest request) {
        SaveWorkflowRequest normalized = normalize(request, true);
        validateAcyclic(normalized.nodes(), normalized.edges());
        return normalized;
    }

    /** 校验导入片段，端点存在性和端口关联在合并后校验。 */
    public SaveWorkflowRequest validateImport(SaveWorkflowRequest request) {
        return normalize(request, false);
    }

    private SaveWorkflowRequest normalize(SaveWorkflowRequest request, boolean complete) {
        validateHeader(request);
        List<WorkflowNodeRequest> nodes = normalizeNodes(request.nodes());
        SaveWorkflowRequest normalized = new SaveWorkflowRequest(
                request.expectedRevision(), request.schemaVersion(), request.name().trim(),
                request.viewport(), nodes, request.edges());
        return new SaveWorkflowRequest(
                normalized.expectedRevision(), normalized.schemaVersion(), normalized.name(),
                normalized.viewport(), nodes, normalizeEdges(normalized, complete));
    }

    private void validateHeader(SaveWorkflowRequest request) {
        if (request == null || request.expectedRevision() == null
                || request.expectedRevision() < 1 || request.expectedRevision() == Long.MAX_VALUE) {
            throw invalid("必须提供有效的工作流版本条件");
        }
        if (!Integer.valueOf(1).equals(request.schemaVersion())) {
            throw invalid("工作流格式版本仅支持 1");
        }
        if (request.name() == null || request.name().isBlank() || request.name().length() > 255) {
            throw invalid("工作流名称不能为空且不能超过 255 字符");
        }
        WorkflowViewport viewport = request.viewport();
        if (viewport == null || !finite(viewport.x()) || !finite(viewport.y())
                || !finite(viewport.zoom()) || viewport.zoom() < 0.1 || viewport.zoom() > 4.0) {
            throw invalid("视口坐标必须为有限数，缩放比例须在 0.1 到 4 之间");
        }
        if (request.nodes() == null || request.edges() == null) {
            throw invalid("工作流必须提供节点与连线列表");
        }
        if (request.nodes().size() > 500 || request.edges().size() > 1000) {
            throw invalid("工作流最多保存 500 个节点和 1000 条连线");
        }
    }

    private List<WorkflowNodeRequest> normalizeNodes(List<WorkflowNodeRequest> requests) {
        List<WorkflowNodeRequest> nodes = new ArrayList<>();
        Set<String> keys = new HashSet<>();
        Set<Long> shotNumbers = new HashSet<>();
        for (WorkflowNodeRequest request : requests) {
            if (request == null || !validKey(request.id())) {
                throw invalid("节点逻辑键只能包含 1 到 80 个字母、数字、下划线或连字符");
            }
            if (!keys.add(request.id())) {
                throw invalid("节点逻辑键重复");
            }
            validateNodeFields(request);
            Map<String, Object> config = normalizeConfig(request.type(), request.config());
            if ("SHOT".equals(request.type()) && config.get("shotNumber") instanceof Number number
                    && !shotNumbers.add(number.longValue())) {
                throw invalid("分镜编号重复");
            }
            nodes.add(new WorkflowNodeRequest(
                    request.id(), request.type(), request.title(), Objects.requireNonNullElse(request.content(), ""),
                    request.position(), config));
        }
        return List.copyOf(nodes);
    }

    private void validateNodeFields(WorkflowNodeRequest request) {
        if (request.type() == null || !NODE_TYPES.contains(request.type())) {
            throw invalid("节点类型不支持");
        }
        if (request.title() == null || request.title().length() > 255) {
            throw invalid("节点标题必须提供且不能超过 255 字符");
        }
        if (request.content() != null && request.content().length() > 10000) {
            throw invalid("节点正文不能超过 10000 字符");
        }
        if (request.position() == null || !finite(request.position().x()) || !finite(request.position().y())) {
            throw invalid("节点坐标必须提供且为有限数");
        }
    }

    private Map<String, Object> normalizeConfig(String type, Map<String, Object> config) {
        if (config == null) {
            return Map.of();
        }
        Set<String> allowed = switch (type) {
            case "SHOT" -> SHOT_FIELDS;
            case "IMAGE" -> IMAGE_FIELDS;
            case "VIDEO" -> VIDEO_FIELDS;
            default -> Set.of();
        };
        Map<String, Object> normalized = new LinkedHashMap<>();
        for (Map.Entry<String, Object> field : config.entrySet()) {
            if (field.getKey() == null || !allowed.contains(field.getKey())) {
                throw invalid("节点配置包含不支持的字段");
            }
            if (field.getValue() != null) {
                validateConfigValue(type, field.getKey(), field.getValue());
                normalized.put(field.getKey(), field.getValue());
            }
        }
        if ("IMAGE".equals(type)) {
            validateImageSelection(normalized);
        } else if ("VIDEO".equals(type)) {
            validateVideoCompatibility(normalized);
        }
        return normalized;
    }

    private void validateConfigValue(String type, String field, Object value) {
        switch (field) {
            case "shotNumber" -> requireIntegerRange(value, 1, Integer.MAX_VALUE);
            case "durationSeconds" -> requireIntegerRange(value, 1, "SHOT".equals(type) ? 60 : 30);
            case "visualDescription", "videoPrompt" -> requireText(value, 10000);
            case "resolution" -> requireChoice(value, "IMAGE".equals(type) ? IMAGE_RESOLUTIONS : VIDEO_RESOLUTIONS);
            case "aspectRatio" -> requireChoice(value, "IMAGE".equals(type) ? IMAGE_RATIOS : VIDEO_RATIOS);
            case "outputFormat" -> requireChoice(value, IMAGE_FORMATS);
            case "provider" -> requireChoice(value, IMAGE_PROVIDERS);
            case "model" -> {
                if ("IMAGE".equals(type)) {
                    requireText(value, 128);
                } else {
                    requireChoice(value, VIDEO_MODELS);
                }
            }
            case "assetId" -> requireResourceId(value);
            case "referenceAssetIds" -> validateResourceIds(value);
            case "generateAudio" -> {
                if (!(value instanceof Boolean)) {
                    throw invalid("音频生成开关必须为布尔值");
                }
            }
            case "seed" -> requireIntegerRange(value, Long.MIN_VALUE, Long.MAX_VALUE);
            default -> throw invalid("节点配置包含不支持的字段");
        }
    }

    private void validateImageSelection(Map<String, Object> config) {
        String provider = (String) config.get("provider");
        String model = (String) config.get("model");
        if (provider == null && model == null) {
            return;
        }
        if (provider == null || model == null || model.isBlank()) {
            throw invalid("图片提供商和模型必须同时提供非空值，或同时使用缺省值");
        }
        if (!ImageProviders.validModel(provider, model)) {
            throw invalid("图片提供商与模型不匹配或模型名称无效");
        }
    }

    private void validateVideoCompatibility(Map<String, Object> config) {
        if (config.get("model") instanceof String model) {
            String error = VideoModelCatalog.partialError(model, config);
            if (error != null) {
                throw invalid(error);
            }
        }
    }

    private void validateResourceIds(Object value) {
        if (!(value instanceof List<?> ids) || ids.size() > 14) {
            throw invalid("参考图必须为最多 14 个资源标识组成的列表");
        }
        for (Object id : ids) {
            requireResourceId(id);
        }
    }

    private void requireResourceId(Object value) {
        if (!(value instanceof String id) || !validKey(id)) {
            throw invalid("素材必须使用受管理的资源标识，不能使用路径或下载地址");
        }
    }

    private void requireText(Object value, int maxLength) {
        if (!(value instanceof String text) || text.length() > maxLength) {
            throw invalid("节点配置文本类型无效或长度超限");
        }
    }

    private void requireChoice(Object value, Set<String> choices) {
        if (!(value instanceof String text) || !choices.contains(text)) {
            throw invalid("节点配置值不支持");
        }
    }

    private void requireIntegerRange(Object value, long minimum, long maximum) {
        BigInteger integer;
        if (value instanceof BigInteger bigInteger) {
            integer = bigInteger;
        } else if (value instanceof Byte || value instanceof Short
                || value instanceof Integer || value instanceof Long) {
            integer = BigInteger.valueOf(((Number) value).longValue());
        } else {
            throw invalid("节点配置数值必须为整数");
        }
        if (integer.compareTo(BigInteger.valueOf(minimum)) < 0 || integer.compareTo(BigInteger.valueOf(maximum)) > 0) {
            throw invalid("节点配置整数超出允许范围");
        }
    }

    private List<WorkflowEdgeRequest> normalizeEdges(SaveWorkflowRequest graph, boolean complete) {
        Map<String, WorkflowNodeRequest> nodes = new LinkedHashMap<>();
        for (WorkflowNodeRequest node : graph.nodes()) {
            nodes.put(node.id(), node);
        }
        List<WorkflowEdgeRequest> edges = new ArrayList<>();
        Set<String> keys = new HashSet<>();
        Set<PortConnection> connections = new HashSet<>();
        for (WorkflowEdgeRequest request : graph.edges()) {
            if (request == null || !validKey(request.id())
                    || !validKey(request.source()) || !validKey(request.target())) {
                throw invalid("连线标识和端点必须使用有效的节点逻辑键");
            }
            if (!keys.add(request.id())) {
                throw invalid("连线逻辑键重复");
            }
            if (request.source().equals(request.target())) {
                throw invalid("节点不能连接自身");
            }
            WorkflowEdgeRequest edge = complete ? normalizePorts(request, nodes) : normalizePartialPorts(request);
            if (complete && !connections.add(new PortConnection(
                    edge.source(), edge.target(), edge.sourceHandle(), edge.targetHandle()))) {
                throw invalid("相同端口之间不能重复连线");
            }
            edges.add(edge);
        }
        return List.copyOf(edges);
    }

    private WorkflowEdgeRequest normalizePorts(WorkflowEdgeRequest edge, Map<String, WorkflowNodeRequest> nodes) {
        WorkflowNodeRequest source = nodes.get(edge.source());
        WorkflowNodeRequest target = nodes.get(edge.target());
        if (source == null || target == null) {
            throw invalid("连线的来源或目标节点不存在");
        }
        String output = switch (source.type()) {
            case "IMAGE" -> "image";
            case "VIDEO" -> "video";
            case "RENDER" -> throw invalid("成片节点没有输出端口");
            default -> "context";
        };
        String sourceHandle = omitted(edge.sourceHandle()) ? output : edge.sourceHandle();
        String targetHandle = omitted(edge.targetHandle()) ? defaultInput(output, target.type()) : edge.targetHandle();
        if (!output.equals(sourceHandle) || !inputPorts(target.type()).contains(targetHandle)
                || !output.equals(inputKind(targetHandle))) {
            throw invalid("节点类型与连线端口不匹配");
        }
        return new WorkflowEdgeRequest(edge.id(), edge.source(), edge.target(), sourceHandle, targetHandle);
    }

    private WorkflowEdgeRequest normalizePartialPorts(WorkflowEdgeRequest edge) {
        String source = omitted(edge.sourceHandle()) ? null : edge.sourceHandle();
        String target = omitted(edge.targetHandle()) ? null : edge.targetHandle();
        if (source != null && !SOURCE_PORTS.contains(source)
                || target != null && !TARGET_PORTS.contains(target)) {
            throw invalid("连线端口不支持");
        }
        return new WorkflowEdgeRequest(edge.id(), edge.source(), edge.target(), source, target);
    }

    private Set<String> inputPorts(String type) {
        return switch (type) {
            case "IMAGE" -> Set.of("context", "referenceImage");
            case "VIDEO" -> Set.of("context", "firstFrame", "lastFrame", "referenceImage");
            case "RENDER" -> Set.of("video");
            default -> Set.of("context");
        };
    }

    private String defaultInput(String output, String targetType) {
        return switch (output) {
            case "image" -> "IMAGE".equals(targetType) ? "referenceImage" : "firstFrame";
            case "video" -> "video";
            default -> "context";
        };
    }

    private String inputKind(String handle) {
        return switch (handle) {
            case "context" -> "context";
            case "referenceImage", "firstFrame", "lastFrame" -> "image";
            case "video" -> "video";
            default -> "";
        };
    }

    private void validateAcyclic(List<WorkflowNodeRequest> nodes, List<WorkflowEdgeRequest> edges) {
        Map<String, Integer> indegrees = new HashMap<>();
        Map<String, List<String>> outgoing = new HashMap<>();
        for (WorkflowNodeRequest node : nodes) {
            indegrees.put(node.id(), 0);
            outgoing.put(node.id(), new ArrayList<>());
        }
        for (WorkflowEdgeRequest edge : edges) {
            indegrees.compute(edge.target(), (key, degree) -> degree + 1);
            outgoing.get(edge.source()).add(edge.target());
        }
        ArrayDeque<String> ready = new ArrayDeque<>();
        indegrees.forEach((key, degree) -> {
            if (degree == 0) {
                ready.add(key);
            }
        });
        int visited = 0;
        while (!ready.isEmpty()) {
            String source = ready.removeFirst();
            visited++;
            for (String target : outgoing.get(source)) {
                int degree = indegrees.compute(target, (key, previous) -> previous - 1);
                if (degree == 0) {
                    ready.addLast(target);
                }
            }
        }
        if (visited != nodes.size()) {
            throw invalid("工作流连线不能形成环");
        }
    }

    private boolean validKey(String key) {
        return key != null && LOGICAL_KEY.matcher(key).matches();
    }

    private boolean finite(Double value) {
        return value != null && Double.isFinite(value);
    }

    private boolean omitted(String port) {
        return port == null || port.isBlank();
    }

    private ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    /** 用于识别端口完全相同的重复连线。 */
    private record PortConnection(
            String source,
            String target,
            String sourceHandle,
            String targetHandle) {
    }
}
