package com.ai168.vedio.service;

import com.ai168.vedio.dto.CreateWorkflowRequest;
import com.ai168.vedio.dto.SaveWorkflowRequest;
import com.ai168.vedio.dto.WorkflowExportFile;
import com.ai168.vedio.dto.WorkflowView;
import java.util.List;

/** 节点工作流管理服务。 */
public interface WorkflowService {
    WorkflowView createWorkflow(String projectId, CreateWorkflowRequest request);

    WorkflowView getWorkflow(String id);

    List<WorkflowView> listWorkflows(String projectId);

    WorkflowView saveWorkflow(String id, SaveWorkflowRequest request);

    WorkflowView importWorkflow(String id, SaveWorkflowRequest request);

    WorkflowExportFile exportWorkflow(String id, String format);
}
