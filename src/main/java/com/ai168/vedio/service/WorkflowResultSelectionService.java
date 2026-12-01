package com.ai168.vedio.service;

import com.ai168.vedio.dto.SelectNodeResultRequest;
import com.ai168.vedio.dto.WorkflowResultCandidateView;
import com.ai168.vedio.dto.WorkflowView;
import java.util.List;

/** 查看并选用图片、视频节点自己的历史成果。 */
public interface WorkflowResultSelectionService {
    List<WorkflowResultCandidateView> listResults(String workflowId, String nodeKey);

    WorkflowView selectResult(String workflowId, String nodeKey, SelectNodeResultRequest request);
}
