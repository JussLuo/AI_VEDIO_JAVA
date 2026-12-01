package com.ai168.vedio.service.impl;

import com.ai168.vedio.dto.CreateWorkflowExecutionRequest;
import com.ai168.vedio.dto.WorkflowExecutionPlan;
import com.ai168.vedio.dto.WorkflowExecutionPreview;
import com.ai168.vedio.dto.WorkflowExecutionView;
import com.ai168.vedio.dto.WorkflowNodeExecutionView;
import com.ai168.vedio.dto.WorkflowNodeInputSnapshot;
import com.ai168.vedio.dto.WorkflowView;
import com.ai168.vedio.entity.WorkflowExecution;
import com.ai168.vedio.entity.WorkflowNodeExecution;
import com.ai168.vedio.mapper.WorkflowExecutionMapper;
import com.ai168.vedio.mapper.WorkflowNodeExecutionMapper;
import com.ai168.vedio.mapper.WorkflowNodeMapper;
import com.ai168.vedio.service.WorkflowExecutionPlanner;
import com.ai168.vedio.service.WorkflowExecutionResources;
import com.ai168.vedio.service.WorkflowExecutionService;
import com.ai168.vedio.service.WorkflowExecutionWorker;
import com.ai168.vedio.service.WorkflowService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** 创建事务先锁工作流行，再检查版本、幂等标识和活动生成节点重叠。 */
@Service
public class WorkflowExecutionServiceImpl implements WorkflowExecutionService {
    private static final Logger LOGGER = LoggerFactory.getLogger(WorkflowExecutionServiceImpl.class);
    private final WorkflowService workflows;
    private final WorkflowExecutionPlanner planner;
    private final WorkflowExecutionMapper executions;
    private final WorkflowNodeExecutionMapper nodes;
    private final ObjectMapper json;
    private final WorkflowExecutionWorker worker;
    private final WorkflowNodeMapper liveNodes;

    public WorkflowExecutionServiceImpl(
            WorkflowService workflows,
            WorkflowExecutionPlanner planner,
            WorkflowExecutionMapper executions,
            WorkflowNodeExecutionMapper nodes,
            ObjectMapper json,
            WorkflowExecutionWorker worker,
            WorkflowNodeMapper liveNodes) {
        this.workflows = workflows;
        this.planner = planner;
        this.executions = executions;
        this.nodes = nodes;
        this.json = json;
        this.worker = worker;
        this.liveNodes = liveNodes;
    }

    @Override
    @Transactional(readOnly = true)
    public WorkflowExecutionPreview preview(String workflowId, CreateWorkflowExecutionRequest request) {
        planner.validateRequest(request, false);
        WorkflowView graph = workflows.getWorkflow(workflowId);
        requireRevision(graph, request.expectedRevision());
        return planner.plan(graph, request).preview();
    }

    @Override
    @Transactional
    public WorkflowExecutionView createExecution(String workflowId, CreateWorkflowExecutionRequest request) {
        planner.validateRequest(request, true);
        if (executions.lockWorkflow(workflowId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "工作流不存在");
        }
        WorkflowExecution existing = executions.selectByRequestId(workflowId, request.requestId()).orElse(null);
        if (existing != null) {
            return view(existing);
        }
        WorkflowView graph = workflows.getWorkflow(workflowId);
        requireRevision(graph, request.expectedRevision());
        WorkflowExecutionPlan plan = planner.plan(graph, request);
        if (!plan.preview().blockedReasons().isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, String.join("；", plan.preview().blockedReasons()));
        }
        List<String> runningKeys = plan.snapshots().stream()
                .filter(snapshot -> snapshot.reusableResult() == null)
                .map(WorkflowNodeInputSnapshot::nodeKey)
                .toList();
        if (!runningKeys.isEmpty() && nodes.countActiveOverlap(workflowId, runningKeys) > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "所选生成节点已有活动执行，请等待完成或核对原任务");
        }
        Instant now = Instant.now();
        WorkflowExecution execution = new WorkflowExecution();
        execution.setId(UUID.randomUUID().toString());
        execution.setWorkflowId(workflowId);
        execution.setProjectId(graph.projectId());
        execution.setWorkflowRevision(graph.revision());
        execution.setRequestId(request.requestId());
        execution.setStatus(runningKeys.isEmpty() ? "SUCCEEDED" : "QUEUED");
        execution.setGraphSnapshotJson(encode(graph));
        execution.setCreatedAt(now);
        execution.setUpdatedAt(now);
        executions.insert(execution);
        for (int index = 0; index < plan.snapshots().size(); index++) {
            insertNode(execution, plan.snapshots().get(index), index);
        }
        return view(execution);
    }

    @Override
    @Transactional(readOnly = true)
    public List<WorkflowExecutionView> listExecutions(String workflowId) {
        workflows.getWorkflow(workflowId);
        return executions.selectByWorkflowId(workflowId).stream().map(this::view).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public WorkflowExecutionView getExecution(String executionId) {
        return view(executions.selectById(executionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "工作流执行不存在")));
    }

    @Override
    public void processPending() {
        for (WorkflowExecution execution : executions.selectPending()) {
            for (WorkflowNodeExecution node : nodes.selectByExecutionId(execution.getId())) {
                try {
                    worker.advance(node.getId());
                } catch (ResponseStatusException exception) {
                    if (exception.getStatusCode().value() == 409) {
                        worker.waitAfterConflict(node.getId());
                    } else {
                        worker.failBeforeDispatch(node.getId());
                    }
                } catch (RuntimeException exception) {
                    LOGGER.warn("工作流节点推进事务未提交，下次从持久化状态恢复：{}", node.getId());
                }
            }
            worker.refreshExecution(execution.getWorkflowId(), execution.getId());
        }
    }

    private void requireRevision(WorkflowView graph, Long expectedRevision) {
        if (!graph.revision().equals(expectedRevision)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "工作流版本已变化，请重新预览后执行");
        }
    }

    private void insertNode(WorkflowExecution execution, WorkflowNodeInputSnapshot snapshot, int index) {
        WorkflowNodeExecution node = new WorkflowNodeExecution();
        node.setId(UUID.randomUUID().toString());
        node.setExecutionId(execution.getId());
        node.setWorkflowId(execution.getWorkflowId());
        node.setNodeKey(snapshot.nodeKey());
        node.setType(snapshot.type());
        node.setNodeRevision(snapshot.nodeRevision());
        node.setTitle(snapshot.title());
        node.setStatus(snapshot.reusableResult() == null ? "QUEUED" : "REUSED");
        node.setInputSnapshotJson(encode(snapshot));
        if (snapshot.reusableResult() != null) {
            node.setOutputType(snapshot.reusableResult().type());
            node.setOutputId(snapshot.reusableResult().id());
        }
        node.setSortOrder(index);
        node.setCreatedAt(execution.getCreatedAt());
        node.setUpdatedAt(execution.getCreatedAt());
        nodes.insert(node);
        if (snapshot.reusableResult() != null) {
            liveNodes.writeExecutionResult(node);
        }
    }

    private WorkflowExecutionView view(WorkflowExecution execution) {
        List<WorkflowNodeExecutionView> nodeViews = nodes.selectByExecutionId(execution.getId()).stream()
                .map(node -> new WorkflowNodeExecutionView(
                        node.getId(), node.getNodeKey(), node.getType(), node.getNodeRevision(), node.getTitle(),
                        node.getStatus(), node.getTaskType(), node.getTaskId(),
                        WorkflowExecutionResources.result(node.getOutputType(), node.getOutputId()),
                        node.getErrorMessage()))
                .toList();
        return new WorkflowExecutionView(
                execution.getId(), execution.getWorkflowId(), execution.getWorkflowRevision(), execution.getRequestId(),
                execution.getStatus(), execution.getCreatedAt(), execution.getUpdatedAt(), nodeViews);
    }

    private String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("保存工作流执行快照失败", exception);
        }
    }
}
