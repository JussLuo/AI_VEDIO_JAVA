package com.ai168.vedio.mapper;

import com.ai168.vedio.entity.WorkflowEdge;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 工作流连线数据访问接口。 */
@Mapper
public interface WorkflowEdgeMapper {
    List<WorkflowEdge> selectByWorkflowId(@Param("workflowId") String workflowId);

    List<WorkflowEdge> selectAllByWorkflowId(@Param("workflowId") String workflowId);

    void insert(WorkflowEdge edge);

    void update(WorkflowEdge edge);

    void softDeleteByWorkflowId(@Param("workflowId") String workflowId);
}
