package com.ai168.vedio.mapper;

import com.ai168.vedio.entity.ProjectVoices;
import com.ai168.vedio.entity.WorkflowSoundPlan;
import com.ai168.vedio.entity.SoundExecution;
import com.ai168.vedio.entity.SoundTask;
import com.ai168.vedio.entity.SoundTaskAttempt;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 声音独立计划、角色与任务存储接口，SQL 全部定义在 XML。 */
@Mapper
public interface SoundMapper {
    Optional<ProjectVoices> voices(@Param("projectId") String projectId);

    void insertVoices(ProjectVoices voices);

    int updateVoices(ProjectVoices voices);

    Optional<WorkflowSoundPlan> plan(@Param("workflowId") String workflowId);

    void insertPlan(WorkflowSoundPlan plan);

    int updatePlan(@Param("plan") WorkflowSoundPlan plan, @Param("expectedRevision") Long expectedRevision);

    void insertExecution(SoundExecution execution);

    Optional<SoundExecution> execution(@Param("id") String id);

    Optional<SoundExecution> request(@Param("workflowId") String workflowId, @Param("requestId") String requestId);

    List<SoundExecution> executions(@Param("workflowId") String workflowId);

    int updateExecution(SoundExecution execution);

    /** 按数据库当前任务原子汇总批次状态，避免工作器旧快照覆盖最终结果。 */
    int refreshExecutionStatus(@Param("executionId") String executionId, @Param("now") Instant now);

    void insertTask(SoundTask task);

    Optional<SoundTask> task(@Param("id") String id);

    Optional<SoundTask> taskForUpdate(@Param("id") String id);

    void insertAttempt(SoundTaskAttempt attempt);

    List<SoundTaskAttempt> attempts(@Param("taskId") String taskId);

    List<SoundTask> tasks(@Param("executionId") String executionId);

    List<SoundTask> reusable(@Param("projectId") String projectId, @Param("fingerprint") String fingerprint);

    List<SoundTask> pending();

    int claim(@Param("id") String id, @Param("token") String token, @Param("now") Instant now);

    int finishTask(SoundTask task);

    int retryTask(@Param("id") String id, @Param("now") Instant now);

    int recoverClaims(@Param("before") Instant before);
}
