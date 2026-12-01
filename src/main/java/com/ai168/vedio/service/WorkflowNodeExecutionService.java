package com.ai168.vedio.service;

import com.ai168.vedio.dto.CloseNodeReviewRequest;
import com.ai168.vedio.dto.WorkflowNodeExecutionDetailView;

/** 读取指定历史节点的原任务，提供用户确认后的本地结束操作。 */
public interface WorkflowNodeExecutionService {
    WorkflowNodeExecutionDetailView getDetail(String executionId, String nodeId);

    WorkflowNodeExecutionDetailView closeReview(String executionId, String nodeId, CloseNodeReviewRequest request);
}
