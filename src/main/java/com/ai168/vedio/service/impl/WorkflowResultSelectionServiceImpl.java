package com.ai168.vedio.service.impl;

import com.ai168.vedio.dto.SelectNodeResultRequest;
import com.ai168.vedio.dto.WorkflowNodeExecutionDetailView;
import com.ai168.vedio.dto.WorkflowResultCandidateView;
import com.ai168.vedio.dto.WorkflowResultView;
import com.ai168.vedio.dto.WorkflowView;
import com.ai168.vedio.entity.Workflow;
import com.ai168.vedio.entity.WorkflowEdge;
import com.ai168.vedio.entity.WorkflowNode;
import com.ai168.vedio.entity.WorkflowNodeExecution;
import com.ai168.vedio.mapper.WorkflowEdgeMapper;
import com.ai168.vedio.mapper.WorkflowExecutionMapper;
import com.ai168.vedio.mapper.WorkflowMapper;
import com.ai168.vedio.mapper.WorkflowNodeExecutionMapper;
import com.ai168.vedio.mapper.WorkflowNodeMapper;
import com.ai168.vedio.service.WorkflowNodeExecutionService;
import com.ai168.vedio.service.WorkflowResultSelectionService;
import com.ai168.vedio.service.WorkflowService;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** 选用只更新当前结果和版本，原任务与执行快照始终保持原样。 */
@Service
public class WorkflowResultSelectionServiceImpl implements WorkflowResultSelectionService {
    private static final Set<String> RESULT_TYPES = Set.of("IMAGE", "VIDEO");
    private final WorkflowMapper workflows;
    private final WorkflowNodeMapper liveNodes;
    private final WorkflowEdgeMapper edges;
    private final WorkflowExecutionMapper executions;
    private final WorkflowNodeExecutionMapper historyNodes;
    private final WorkflowNodeExecutionService details;
    private final WorkflowService workflowService;

    public WorkflowResultSelectionServiceImpl(
            WorkflowMapper workflows,
            WorkflowNodeMapper liveNodes,
            WorkflowEdgeMapper edges,
            WorkflowExecutionMapper executions,
            WorkflowNodeExecutionMapper historyNodes,
            WorkflowNodeExecutionService details,
            WorkflowService workflowService) {
        this.workflows = workflows;
        this.liveNodes = liveNodes;
        this.edges = edges;
        this.executions = executions;
        this.historyNodes = historyNodes;
        this.details = details;
        this.workflowService = workflowService;
    }

    @Override
    @Transactional(readOnly = true)
    public List<WorkflowResultCandidateView> listResults(String workflowId, String nodeKey) {
        Workflow workflow = requireWorkflow(workflowId, false);
        WorkflowNode current = requireCurrent(liveNodes.selectByWorkflowId(workflowId), nodeKey);
        Map<String, WorkflowResultCandidateView> candidates = new LinkedHashMap<>();
        for (WorkflowNodeExecution history : historyNodes.selectByWorkflowAndNodeKey(workflowId, nodeKey)) {
            if (!nodeKey.equals(history.getNodeKey()) || !current.getType().equals(history.getType())) {
                continue;
            }
            var execution = executions.selectById(history.getExecutionId()).orElse(null);
            if (execution == null || !workflowId.equals(execution.getWorkflowId())
                    || !workflow.getProjectId().equals(execution.getProjectId())) {
                continue;
            }
            WorkflowNodeExecutionDetailView detail = details.getDetail(history.getExecutionId(), history.getId());
            if (detail.result() == null && !Set.of("SUCCEEDED", "REUSED").contains(history.getStatus())
                    && (detail.task() == null || !"SUCCEEDED".equals(detail.task().status()))) {
                continue;
            }
            WorkflowResultCandidateView candidate = candidate(detail, current);
            String key = candidate.result() == null ? "missing-" + history.getId()
                    : candidate.result().type() + "-" + candidate.result().id();
            WorkflowResultCandidateView previous = candidates.get(key);
            if (previous == null || !previous.selectable() && candidate.selectable()
                    || previous.selectable() == candidate.selectable() && previous.reused() && !candidate.reused()) {
                candidates.put(key, candidate);
            }
        }
        return candidates.values().stream()
                .sorted(Comparator.comparing(
                        WorkflowResultCandidateView::createdAt,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
    }

    @Override
    @Transactional
    public WorkflowView selectResult(String workflowId, String nodeKey, SelectNodeResultRequest request) {
        if (request == null || request.expectedRevision() == null
                || request.expectedRevision() < 1 || request.expectedRevision() == Long.MAX_VALUE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请提供有效的当前工作流版本");
        }
        Workflow workflow = requireWorkflow(workflowId, true);
        if (!request.expectedRevision().equals(workflow.getRevision())) {
            throw conflict("工作流版本已变化，请重新读取后选用结果");
        }
        List<WorkflowNode> currentNodes = liveNodes.selectAllByWorkflowIdForUpdate(workflowId);
        WorkflowNode current = requireCurrent(currentNodes, nodeKey);
        var execution = executions.selectById(request.executionId()).orElse(null);
        if (execution == null || !workflowId.equals(execution.getWorkflowId())
                || !workflow.getProjectId().equals(execution.getProjectId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "历史结果不属于当前工作流");
        }
        WorkflowNodeExecutionDetailView detail = details.getDetail(request.executionId(), request.nodeExecutionId());
        if (!nodeKey.equals(detail.node().nodeKey()) || !current.getType().equals(detail.node().type())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "只能选用当前节点同类型的历史结果");
        }
        if (!usable(detail)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "历史结果尚未完成或托管文件已不可用");
        }
        WorkflowResultView result = detail.result();
        if (selected(current, result)) {
            return workflowService.getWorkflow(workflowId);
        }
        Set<String> descendants = descendants(workflowId, nodeKey);
        for (WorkflowNode node : currentNodes) {
            if (Boolean.TRUE.equals(node.getDeleted())) {
                continue;
            }
            if ((node == current || descendants.contains(node.getNodeKey()))
                    && (node.getRevision() == null || node.getRevision() == Long.MAX_VALUE)) {
                throw conflict("节点版本无法继续更新，请重新读取工作流");
            }
        }
        Instant now = Instant.now();
        Long revision = current.getRevision();
        current.setOutputType(result.type());
        current.setOutputId(result.id());
        current.setRevision(revision + 1);
        current.setStatus("SUCCEEDED");
        current.setStale(false);
        current.setUpdatedAt(now);
        if (liveNodes.selectHistoricalResult(current, revision) != 1) {
            throw conflict("当前节点已变化，请重新读取后选用结果");
        }
        for (WorkflowNode node : currentNodes) {
            if (Boolean.TRUE.equals(node.getDeleted()) || !descendants.contains(node.getNodeKey())) {
                continue;
            }
            node.setRevision(node.getRevision() + 1);
            node.setStale(true);
            node.setStatus(node.getContent() == null || node.getContent().isBlank() ? "DRAFT" : "READY");
            node.setUpdatedAt(now);
            liveNodes.update(node);
        }
        workflow.setUpdatedAt(now);
        if (workflows.updateWithRevision(workflow, request.expectedRevision()) != 1) {
            throw conflict("工作流版本已变化，选用操作已回滚");
        }
        return workflowService.getWorkflow(workflowId);
    }

    private Workflow requireWorkflow(String id, boolean lock) {
        return (lock ? workflows.selectByIdForUpdate(id) : workflows.selectById(id))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "工作流不存在"));
    }

    private WorkflowNode requireCurrent(List<WorkflowNode> nodes, String key) {
        WorkflowNode current = nodes.stream()
                .filter(node -> key.equals(node.getNodeKey()) && !Boolean.TRUE.equals(node.getDeleted()))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "当前节点不存在"));
        if (!RESULT_TYPES.contains(current.getType())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "只有图片和视频节点支持选用历史结果");
        }
        return current;
    }

    private boolean usable(WorkflowNodeExecutionDetailView detail) {
        if (detail.result() == null || !detail.node().type().equals(detail.result().type())) {
            return false;
        }
        if (detail.task() != null) {
            return "SUCCEEDED".equals(detail.task().status()) && detail.task().result() != null;
        }
        return Set.of("SUCCEEDED", "REUSED").contains(detail.node().status());
    }

    private boolean selected(WorkflowNode current, WorkflowResultView result) {
        return result != null && !Boolean.TRUE.equals(current.getStale()) && "SUCCEEDED".equals(current.getStatus())
                && Objects.equals(current.getOutputType(), result.type())
                && Objects.equals(current.getOutputId(), result.id());
    }

    private WorkflowResultCandidateView candidate(WorkflowNodeExecutionDetailView detail, WorkflowNode current) {
        boolean usable = usable(detail);
        var task = detail.task();
        return new WorkflowResultCandidateView(
                detail.executionId(), detail.node().id(), detail.node().nodeKey(), detail.node().nodeRevision(),
                detail.node().title(), task == null || task.createdAt() == null ? detail.createdAt() : task.createdAt(),
                task == null ? null : task.provider(), task == null ? null : task.model(), task == null,
                detail.result(), usable && selected(current, detail.result()), usable,
                usable ? null : "历史结果尚未完成或托管文件已不可用");
    }

    private Set<String> descendants(String workflowId, String key) {
        Map<String, List<String>> outgoing = new HashMap<>();
        for (WorkflowEdge edge : edges.selectByWorkflowId(workflowId)) {
            outgoing.computeIfAbsent(edge.getSourceKey(), ignored -> new ArrayList<>())
                    .add(edge.getTargetKey());
        }
        Set<String> visited = new HashSet<>();
        ArrayDeque<String> pending = new ArrayDeque<>();
        pending.add(key);
        visited.add(key);
        while (!pending.isEmpty()) {
            for (String target : outgoing.getOrDefault(pending.removeFirst(), List.of())) {
                if (visited.add(target)) {
                    pending.addLast(target);
                }
            }
        }
        visited.remove(key);
        return visited;
    }

    private ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
