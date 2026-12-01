package com.ai168.vedio.controller;

import com.ai168.vedio.dto.CreateWorkflowExecutionRequest;
import com.ai168.vedio.dto.WorkflowExecutionPreview;
import com.ai168.vedio.dto.WorkflowExecutionView;
import com.ai168.vedio.dto.CloseNodeReviewRequest;
import com.ai168.vedio.dto.WorkflowNodeExecutionDetailView;
import com.ai168.vedio.service.WorkflowExecutionService;
import com.ai168.vedio.service.WorkflowNodeExecutionService;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 工作流执行 REST 资源，预览不触发任务创建。 */
@RestController
public class WorkflowExecutionController {
    private final WorkflowExecutionService executions;
    private final WorkflowNodeExecutionService nodeExecutions;

    public WorkflowExecutionController(WorkflowExecutionService executions, WorkflowNodeExecutionService nodeExecutions) {
        this.executions = executions;
        this.nodeExecutions = nodeExecutions;
    }

    @PostMapping("/api/workflows/{id}/execution-previews")
    public WorkflowExecutionPreview preview(@PathVariable String id, @RequestBody CreateWorkflowExecutionRequest request) {
        return executions.preview(id, request);
    }

    @PostMapping("/api/workflows/{id}/executions")
    public ResponseEntity<WorkflowExecutionView> create(@PathVariable String id, @RequestBody CreateWorkflowExecutionRequest request) {
        WorkflowExecutionView execution = executions.createExecution(id, request);
        return ResponseEntity.accepted()
                .location(URI.create("/api/workflow-executions/" + execution.id()))
                .body(execution);
    }

    @GetMapping("/api/workflows/{id}/executions")
    public List<WorkflowExecutionView> list(@PathVariable String id) {
        return executions.listExecutions(id);
    }

    @GetMapping("/api/workflow-executions/{id}")
    public WorkflowExecutionView get(@PathVariable String id) {
        return executions.getExecution(id);
    }

    @GetMapping("/api/workflow-executions/{executionId}/node-executions/{nodeId}")
    public WorkflowNodeExecutionDetailView detail(@PathVariable String executionId, @PathVariable String nodeId) {
        return nodeExecutions.getDetail(executionId, nodeId);
    }

    @PostMapping("/api/workflow-executions/{executionId}/node-executions/{nodeId}/closures")
    public WorkflowNodeExecutionDetailView close(@PathVariable String executionId, @PathVariable String nodeId, @Valid @RequestBody CloseNodeReviewRequest request) {
        return nodeExecutions.closeReview(executionId, nodeId, request);
    }
}
