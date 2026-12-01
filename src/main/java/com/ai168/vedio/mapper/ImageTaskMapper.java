package com.ai168.vedio.mapper;

import com.ai168.vedio.entity.ImageTask;
import java.util.List;
import java.util.Optional;
import java.time.Instant;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 图片任务持久化与同项目创建互斥。 */
@Mapper
public interface ImageTaskMapper {
    Optional<String> lockProject(@Param("projectId") String projectId);

    void insert(ImageTask task);

    int countActiveByInput(ImageTask task);

    Optional<ImageTask> selectById(@Param("id") String id);

    Optional<ImageTask> selectForUpdate(@Param("id") String id);

    List<ImageTask> selectByProjectId(@Param("projectId") String projectId);

    List<ImageTask> selectPending();

    int claimQueued(ImageTask task);

    int updateState(@Param("task") ImageTask task, @Param("expectedStatus") String expectedStatus);

    int complete(ImageTask task);

    int completeSubmitted(ImageTask task);

    int closeReview(@Param("task") ImageTask task, @Param("expectedUpdatedAt") Instant expectedUpdatedAt);
}
