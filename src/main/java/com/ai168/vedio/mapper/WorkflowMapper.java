package com.ai168.vedio.mapper;

import com.ai168.vedio.entity.Workflow;
import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 工作流主表访问接口。 */
@Mapper
public interface WorkflowMapper {
    void insert(Workflow workflow);

    Optional<Workflow> selectById(@Param("id") String id);

    /** 图写入前锁定父行并读取当前版本，与执行完成回写采用相同锁顺序。 */
    Optional<Workflow> selectByIdForUpdate(@Param("id") String id);

    List<Workflow> selectByProjectId(@Param("projectId") String projectId);

    int updateWithRevision(@Param("workflow") Workflow workflow, @Param("expectedRevision") Long expectedRevision);
}
