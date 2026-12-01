CREATE TABLE IF NOT EXISTS sound_retry_requests (
    execution_id VARCHAR(32) NOT NULL COMMENT '所属声音批次标识',
    request_id VARCHAR(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '批量重试幂等标识',
    task_ids_json LONGTEXT NOT NULL COMMENT '本次重新排队的任务标识快照',
    created_at VARCHAR(30) NOT NULL COMMENT '排队请求创建时间',
    PRIMARY KEY (execution_id, request_id),
    CONSTRAINT fk_sound_retry_execution FOREIGN KEY (execution_id) REFERENCES sound_executions(id)
) COMMENT='声音批量重试幂等排队记录';
