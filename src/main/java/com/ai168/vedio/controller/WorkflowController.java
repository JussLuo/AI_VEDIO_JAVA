package com.ai168.vedio.controller;

import com.ai168.vedio.dto.CreateWorkflowRequest;
import com.ai168.vedio.dto.SaveWorkflowRequest;
import com.ai168.vedio.dto.SelectNodeResultRequest;
import com.ai168.vedio.dto.WorkflowResultCandidateView;
import com.ai168.vedio.dto.WorkflowExportFile;
import com.ai168.vedio.dto.WorkflowView;
import com.ai168.vedio.service.WorkflowService;
import com.ai168.vedio.service.WorkflowResultSelectionService;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 节点工作流 REST 接口。 */
@RestController
public class WorkflowController {
    private final WorkflowService workflowService;
    private final WorkflowResultSelectionService results;

    public WorkflowController(WorkflowService workflowService, WorkflowResultSelectionService results) {
        this.workflowService = workflowService;
        this.results = results;
    }

    @GetMapping("/api/projects/{projectId}/workflows")
    public List<WorkflowView> listWorkflows(@PathVariable String projectId) {
        return workflowService.listWorkflows(projectId);
    }

    @GetMapping("/api/workflows/{id}")
    public WorkflowView getWorkflow(@PathVariable String id) {
        return workflowService.getWorkflow(id);
    }

    @GetMapping("/api/workflows/{id}/nodes/{key}/result-candidates")
    public List<WorkflowResultCandidateView> listResults(@PathVariable String id, @PathVariable String key) {
        return results.listResults(id, key);
    }

    @PostMapping("/api/workflows/{id}/nodes/{key}/result-selections")
    public WorkflowView selectResult(@PathVariable String id, @PathVariable String key, @Valid @RequestBody SelectNodeResultRequest request) {
        return results.selectResult(id, key, request);
    }

    @PutMapping("/api/workflows/{id}")
    public WorkflowView saveWorkflow(@PathVariable String id, @RequestBody SaveWorkflowRequest request) {
        return workflowService.saveWorkflow(id, request);
    }

    @PostMapping("/api/workflows/{id}/imports")
    public WorkflowView importWorkflow(@PathVariable String id, @RequestBody SaveWorkflowRequest request) {
        return workflowService.importWorkflow(id, request);
    }

    @GetMapping("/api/workflows/{id}/exports")
    public ResponseEntity<byte[]> exportWorkflow(@PathVariable String id, @RequestParam(defaultValue = "json") String format) {
        WorkflowExportFile exported = workflowService.exportWorkflow(id, format);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(exported.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(exported.filename()).build().toString())
                .body(exported.content());
    }

    @PostMapping("/api/projects/{projectId}/workflows")
    public ResponseEntity<WorkflowView> createWorkflow(@PathVariable String projectId, @Valid @RequestBody CreateWorkflowRequest request) {
        WorkflowView workflow = workflowService.createWorkflow(projectId, request);
        return ResponseEntity.created(URI.create("/api/workflows/" + workflow.id())).body(workflow);
    }
}
