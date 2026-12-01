package com.ai168.vedio.mapper;

import com.ai168.vedio.entity.WorkflowNode;
import com.ai168.vedio.entity.WorkflowNodeExecution;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 工作流节点数据访问接口。 */
@Mapper
public interface WorkflowNodeMapper {
    List<WorkflowNode> selectByWorkflowId(@Param("workflowId") String workflowId);

    List<WorkflowNode> selectAllByWorkflowId(@Param("workflowId") String workflowId);

    /** 在父行锁内当前读取节点，避免 RR 一致性快照覆盖刚完成的执行状态。 */
    List<WorkflowNode> selectAllByWorkflowIdForUpdate(@Param("workflowId") String workflowId);

    void insert(WorkflowNode node);

    void update(WorkflowNode node);

    /** 人工选用提升节点版本，使旧执行完成回写不能覆盖该结果。 */
    int selectHistoricalResult(@Param("node") WorkflowNode node, @Param("revision") Long revision);

    void softDeleteByWorkflowId(@Param("workflowId") String workflowId);

    int writeExecutionResult(WorkflowNodeExecution execution);

    int writeExecutionStatus(WorkflowNodeExecution execution);
}
