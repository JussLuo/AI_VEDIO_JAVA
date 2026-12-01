package com.ai168.vedio.service;

import com.ai168.vedio.dto.WorkflowDispatchRequest;
import com.ai168.vedio.dto.WorkflowTaskProgress;
import com.ai168.vedio.dto.WorkflowTaskReference;

/** 工作流仅排队下层数据库任务；付费网络调用由已有图片和视频队列负责。 */
public interface WorkflowTaskGateway {
    WorkflowTaskReference enqueue(WorkflowDispatchRequest request);

    WorkflowTaskProgress inspect(String projectId, WorkflowTaskReference reference);
}
