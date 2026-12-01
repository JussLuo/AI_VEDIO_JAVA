package com.ai168.vedio.service;

import com.ai168.vedio.dto.WorkflowDispatchRequest;
import com.ai168.vedio.dto.WorkflowNodeInputSnapshot;
import com.ai168.vedio.dto.WorkflowResultView;
import com.ai168.vedio.dto.WorkflowTaskProgress;
import com.ai168.vedio.dto.WorkflowTaskReference;
import com.ai168.vedio.entity.WorkflowExecution;
import com.ai168.vedio.entity.WorkflowNodeExecution;
import com.ai168.vedio.mapper.WorkflowExecutionMapper;
import com.ai168.vedio.mapper.WorkflowNodeExecutionMapper;
import com.ai168.vedio.mapper.WorkflowNodeMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 每次节点推进使用独立事务，数据库认领、下层排队和任务引用绑定共同提交。 */
@Component
public class WorkflowExecutionWorker {
    private static final Set<String> COMPLETED = Set.of("SUCCEEDED", "REUSED");
    private static final Set<String> TERMINAL = Set.of("SUCCEEDED", "REUSED", "FAILED", "BLOCKED");
    private final WorkflowExecutionMapper executions;
    private final WorkflowNodeExecutionMapper nodes;
    private final WorkflowNodeMapper liveNodes;
    private final WorkflowTaskGateway gateway;
    private final ObjectMapper json;

    public WorkflowExecutionWorker(
            WorkflowExecutionMapper executions,
            WorkflowNodeExecutionMapper nodes,
            WorkflowNodeMapper liveNodes,
            WorkflowTaskGateway gateway,
            ObjectMapper json) {
        this.executions = executions;
        this.nodes = nodes;
        this.liveNodes = liveNodes;
        this.gateway = gateway;
        this.json = json;
    }

    @Transactional
    public void advance(String nodeId) {
        WorkflowNodeExecution node = lockNode(nodeId);
        if (node == null || TERMINAL.contains(node.getStatus())) {
            return;
        }
        WorkflowExecution execution = executions.selectById(node.getExecutionId()).orElseThrow();
        if (node.getTaskId() != null) {
            inspect(execution, node);
            return;
        }
        WorkflowNodeInputSnapshot input = snapshot(node);
        Map<String, WorkflowNodeExecution> byKey = new HashMap<>();
        for (WorkflowNodeExecution dependency : nodes.selectByExecutionId(node.getExecutionId())) {
            byKey.put(dependency.getNodeKey(), dependency);
        }
        for (String key : input.dependsOn()) {
            WorkflowNodeExecution dependency = byKey.get(key);
            if (dependency == null || Set.of("FAILED", "BLOCKED").contains(dependency.getStatus())) {
                change(node, "BLOCKED", "依赖 " + key + " 已失败或被阻断");
                return;
            }
            if (!COMPLETED.contains(dependency.getStatus())) {
                change(node, "WAITING", "等待依赖 " + key + " 完成或核对原任务");
                return;
            }
        }
        if (nodes.claimQueued(nodeId) != 1) {
            return;
        }
        Map<String, WorkflowResultView> results = new HashMap<>();
        for (WorkflowNodeExecution dependency : byKey.values()) {
            if (COMPLETED.contains(dependency.getStatus())) {
                results.put(dependency.getNodeKey(), WorkflowExecutionResources.result(
                        dependency.getOutputType(), dependency.getOutputId()));
            }
        }
        WorkflowDispatchRequest request = new WorkflowDispatchRequest(execution, input, Map.copyOf(results));
        WorkflowTaskReference task = gateway.enqueue(request);
        node.setTaskType(task.taskType());
        node.setTaskId(task.taskId());
        node.setStatus("RUNNING");
        node.setUpdatedAt(Instant.now());
        if (nodes.bindTask(node) != 1) {
            throw new IllegalStateException("工作流任务引用绑定未成功，回滚本次下层排队");
        }
        liveNodes.writeExecutionStatus(node);
    }

    @Transactional
    public void waitAfterConflict(String nodeId) {
        WorkflowNodeExecution node = lockNode(nodeId);
        if (node != null && node.getTaskId() == null && Set.of("QUEUED", "WAITING").contains(node.getStatus())) {
            change(node, "WAITING", "下层已有活动任务，等待结束后创建本次已确认的任务");
        }
    }

    @Transactional
    public void failBeforeDispatch(String nodeId) {
        WorkflowNodeExecution node = lockNode(nodeId);
        if (node != null && node.getTaskId() == null && Set.of("QUEUED", "WAITING").contains(node.getStatus())) {
            change(node, "FAILED", "执行快照的输入或托管来源已不可用，请重新预览后明确执行");
        }
    }

    /** 先锁定工作流再读取批次，避免 RR 下将已完成状态聚合为旧状态。 */
    @Transactional
    public void refreshExecution(String workflowId, String executionId) {
        if (executions.lockWorkflow(workflowId).isEmpty()) {
            return;
        }
        WorkflowExecution execution = executions.selectById(executionId).orElse(null);
        if (execution == null || !workflowId.equals(execution.getWorkflowId())) {
            return;
        }
        List<WorkflowNodeExecution> state = nodes.selectByExecutionId(executionId);
        String status;
        if (state.stream().anyMatch(node -> "NEEDS_REVIEW".equals(node.getStatus()))) {
            status = "NEEDS_REVIEW";
        } else if (state.stream().anyMatch(node -> !TERMINAL.contains(node.getStatus()))) {
            status = state.stream().anyMatch(node -> node.getTaskId() != null) ? "RUNNING" : "QUEUED";
        } else if (state.stream().anyMatch(node -> Set.of("FAILED", "BLOCKED").contains(node.getStatus()))) {
            status = "FAILED";
        } else {
            status = "SUCCEEDED";
        }
        execution.setStatus(status);
        execution.setUpdatedAt(Instant.now());
        executions.updateStatus(execution);
    }

    private WorkflowNodeExecution lockNode(String id) {
        WorkflowNodeExecution initial = nodes.selectById(id).orElse(null);
        if (initial == null || executions.lockWorkflow(initial.getWorkflowId()).isEmpty()) {
            return null;
        }
        return nodes.selectForUpdate(id).orElse(null);
    }

    private void inspect(WorkflowExecution execution, WorkflowNodeExecution node) {
        WorkflowTaskProgress progress = gateway.inspect(execution.getProjectId(),
                new WorkflowTaskReference(node.getTaskType(), node.getTaskId()));
        if (progress.result() != null) {
            node.setOutputType(progress.result().type());
            node.setOutputId(progress.result().id());
        }
        change(node, progress.status(), progress.errorMessage());
        if ("SUCCEEDED".equals(node.getStatus())) {
            liveNodes.writeExecutionResult(node);
        }
    }

    private void change(WorkflowNodeExecution node, String status, String message) {
        String previous = node.getStatus();
        node.setStatus(status);
        node.setErrorMessage(message);
        node.setUpdatedAt(Instant.now());
        if (nodes.updateState(node, previous) != 1) {
            throw new IllegalStateException("工作流执行状态更新冲突");
        }
        liveNodes.writeExecutionStatus(node);
    }

    private WorkflowNodeInputSnapshot snapshot(WorkflowNodeExecution node) {
        try {
            return json.readValue(node.getInputSnapshotJson(), WorkflowNodeInputSnapshot.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("工作流节点输入快照损坏", exception);
        }
    }
}
