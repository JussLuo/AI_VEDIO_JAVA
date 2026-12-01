package com.ai168.vedio.mapper;

import com.ai168.vedio.entity.SoundExecution;
import com.ai168.vedio.entity.SoundRetryRequest;
import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 批量重试幂等记录及批次事务锁，SQL统一放入XML。 */
@Mapper
public interface SoundRetryMapper {
    Optional<SoundExecution> executionForUpdate(@Param("id") String id);

    boolean exists(@Param("executionId") String executionId, @Param("requestId") String requestId);

    void insert(SoundRetryRequest request);
}
