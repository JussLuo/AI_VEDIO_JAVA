package com.ai168.vedio.service;

import com.ai168.vedio.dto.CreateImageTaskRequest;
import com.ai168.vedio.dto.ImageModelSnapshot;
import com.ai168.vedio.entity.ImageTask;
import java.util.List;
import java.util.Optional;
import java.time.Instant;

/** 图片任务的创建、读取、项目列表和后台处理服务。 */
public interface ImageTaskService {
    ImageTask createTask(String projectId, CreateImageTaskRequest request);

    ImageTask createSnapshotTask(String projectId, CreateImageTaskRequest request, ImageModelSnapshot snapshot);

    Optional<ImageTask> findTaskById(String id);

    Optional<ImageTask> findFreshTaskById(String id);

    boolean isSubmitting(String id);

    /** 结束已中断的本地直接交付图片记录，保留原上游请求。 */
    ImageTask closeReview(String projectId, String taskId, Instant expectedUpdatedAt);

    List<ImageTask> listProjectTasks(String projectId);

    void processPending();
}
