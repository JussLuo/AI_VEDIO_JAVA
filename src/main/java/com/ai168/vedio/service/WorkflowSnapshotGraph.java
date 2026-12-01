package com.ai168.vedio.service;

import com.ai168.vedio.dto.WorkflowEdgeRequest;
import com.ai168.vedio.dto.WorkflowNodeView;
import com.ai168.vedio.dto.WorkflowView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/** 单次规划的稳定拓扑索引，不读取或修改持久化画布。 */
public final class WorkflowSnapshotGraph {
    private final Map<String, WorkflowNodeView> nodes = new LinkedHashMap<>();
    private final Map<String, List<WorkflowEdgeRequest>> incoming = new HashMap<>();
    private final List<WorkflowNodeView> ordered;

    public WorkflowSnapshotGraph(WorkflowView graph) {
        Map<String, Integer> positions = new HashMap<>();
        for (WorkflowNodeView node : graph.nodes()) {
            positions.put(node.id(), nodes.size());
            nodes.put(node.id(), node);
            incoming.put(node.id(), new ArrayList<>());
        }
        Map<String, List<String>> outgoing = new HashMap<>();
        Map<String, Integer> degrees = new HashMap<>();
        nodes.keySet().forEach(key -> degrees.put(key, 0));
        for (WorkflowEdgeRequest edge : graph.edges()) {
            incoming.get(edge.target()).add(edge);
            outgoing.computeIfAbsent(edge.source(), key -> new ArrayList<>()).add(edge.target());
            degrees.compute(edge.target(), (key, value) -> value + 1);
        }
        PriorityQueue<String> ready = new PriorityQueue<>((left, right) ->
                Integer.compare(positions.get(left), positions.get(right)));
        degrees.forEach((key, value) -> {
            if (value == 0) {
                ready.add(key);
            }
        });
        List<WorkflowNodeView> sorted = new ArrayList<>();
        while (!ready.isEmpty()) {
            String key = ready.remove();
            sorted.add(nodes.get(key));
            for (String target : outgoing.getOrDefault(key, List.of())) {
                if (degrees.compute(target, (ignored, value) -> value - 1) == 0) {
                    ready.add(target);
                }
            }
        }
        if (sorted.size() != nodes.size()) {
            throw new IllegalStateException("持久化工作流包含循环依赖");
        }
        ordered = List.copyOf(sorted);
    }

    public WorkflowNodeView node(String key) {
        return nodes.get(key);
    }

    public List<WorkflowNodeView> ordered() {
        return ordered;
    }

    public List<WorkflowEdgeRequest> incoming(String key) {
        return List.copyOf(incoming.getOrDefault(key, List.of()));
    }

    /** 沿所有连线收集祖先，保留参考图等像素生成依赖。 */
    public List<WorkflowNodeView> ancestors(String key) {
        Set<String> visited = new HashSet<>();
        collectAncestors(key, visited);
        return ordered.stream().filter(node -> visited.contains(node.id())).toList();
    }

    /** 仅沿语义上下文端口收集祖先，按稳定依赖顺序去重。 */
    public List<WorkflowNodeView> contextAncestors(String key) {
        Set<String> visited = new HashSet<>();
        collectContextAncestors(key, visited);
        return ordered.stream().filter(node -> visited.contains(node.id())).toList();
    }

    /** 在各条语义链第一次遇到分镜时确定当前分镜，停止向更早分镜递归。 */
    public List<WorkflowNodeView> contextShots(String key) {
        Set<String> visited = new HashSet<>();
        Set<String> shots = new HashSet<>();
        collectContextShots(key, visited, shots);
        return ordered.stream().filter(node -> shots.contains(node.id())).toList();
    }

    private void collectAncestors(String key, Set<String> visited) {
        for (WorkflowEdgeRequest edge : incoming(key)) {
            if (visited.add(edge.source())) {
                collectAncestors(edge.source(), visited);
            }
        }
    }

    private void collectContextAncestors(String key, Set<String> visited) {
        for (WorkflowEdgeRequest edge : incoming(key)) {
            if (isContext(edge) && visited.add(edge.source())) {
                collectContextAncestors(edge.source(), visited);
            }
        }
    }

    private void collectContextShots(String key, Set<String> visited, Set<String> shots) {
        for (WorkflowEdgeRequest edge : incoming(key)) {
            if (!isContext(edge) || !visited.add(edge.source())) {
                continue;
            }
            WorkflowNodeView source = node(edge.source());
            if ("SHOT".equals(source.type())) {
                shots.add(source.id());
            } else {
                collectContextShots(source.id(), visited, shots);
            }
        }
    }

    private boolean isContext(WorkflowEdgeRequest edge) {
        return "context".equals(edge.sourceHandle()) && "context".equals(edge.targetHandle());
    }
}
