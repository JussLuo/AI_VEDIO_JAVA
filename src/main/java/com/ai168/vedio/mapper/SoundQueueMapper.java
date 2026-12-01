package com.ai168.vedio.mapper;

import com.ai168.vedio.entity.SoundQueueState;
import java.time.Instant;
import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 声音供应商名额使用数据库门闩串行分配，SQL集中于XML。 */
@Mapper
public interface SoundQueueMapper {
    String lockGate();

    Instant cooldownUntil();

    int activeCount();

    Optional<SoundQueueState> state(@Param("taskId") String taskId);

    void insertState(SoundQueueState state);

    int updateState(SoundQueueState state);

    int extendCooldown(@Param("until") Instant until);
}
