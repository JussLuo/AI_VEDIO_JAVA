package com.ai168.vedio.service;

import com.ai168.vedio.dto.CreateWorkflowExecutionRequest;
import com.ai168.vedio.dto.WorkflowExecutionPreview;
import com.ai168.vedio.dto.WorkflowExecutionView;
import java.util.List;

/** 工作流执行预览、幂等创建和持久化历史查询。 */
public interface WorkflowExecutionService {
    WorkflowExecutionPreview preview(String workflowId, CreateWorkflowExecutionRequest request);

    WorkflowExecutionView createExecution(String workflowId, CreateWorkflowExecutionRequest request);

    List<WorkflowExecutionView> listExecutions(String workflowId);

    WorkflowExecutionView getExecution(String executionId);

    /** 推进持久化批次，生产由后台调度调用，也支持主动恢复。 */
    void processPending();
}
