package com.ai168.vedio.mapper;

import com.ai168.vedio.entity.WorkflowNodeExecution;
import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 节点执行持久化与活动重叠检测。 */
@Mapper
public interface WorkflowNodeExecutionMapper {
    /** 查询同一节点的全部生成历史，按生成时间倒序展示。 */
    List<WorkflowNodeExecution> selectByWorkflowAndNodeKey(@Param("workflowId") String workflowId, @Param("nodeKey") String nodeKey);

    void insert(WorkflowNodeExecution execution);

    List<WorkflowNodeExecution> selectByExecutionId(@Param("executionId") String executionId);

    int countActiveOverlap(@Param("workflowId") String workflowId, @Param("nodeKeys") List<String> nodeKeys);

    Optional<WorkflowNodeExecution> selectById(@Param("id") String id);

    Optional<WorkflowNodeExecution> selectForUpdate(@Param("id") String id);

    int claimQueued(@Param("id") String id);

    int bindTask(WorkflowNodeExecution execution);

    int updateState(@Param("node") WorkflowNodeExecution node, @Param("expectedStatus") String expectedStatus);
}
