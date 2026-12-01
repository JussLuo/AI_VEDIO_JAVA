package com.ai168.vedio.mapper;

import com.ai168.vedio.entity.WorkflowExecution;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 工作流执行批次和工作流行锁数据访问。 */
@Mapper
public interface WorkflowExecutionMapper {
    Optional<String> lockWorkflow(@Param("workflowId") String workflowId);

    void insert(WorkflowExecution execution);

    Optional<WorkflowExecution> selectById(@Param("id") String id);

    Optional<WorkflowExecution> selectByRequestId(@Param("workflowId") String workflowId, @Param("requestId") String requestId);

    List<WorkflowExecution> selectByWorkflowId(@Param("workflowId") String workflowId);

    List<WorkflowExecution> selectPending();

    void updateStatus(WorkflowExecution execution);

    Optional<String> selectScriptId(@Param("workflowId") String workflowId);

    void insertScriptBinding(@Param("workflowId") String workflowId, @Param("scriptId") String scriptId, @Param("createdAt") Instant createdAt);
}
