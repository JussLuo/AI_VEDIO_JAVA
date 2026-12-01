CREATE TABLE IF NOT EXISTS sound_task_attempts (
    id VARCHAR(32) PRIMARY KEY NOT NULL COMMENT '声音尝试历史标识',
    task_id VARCHAR(32) NOT NULL COMMENT '所属声音逻辑任务标识',
    status VARCHAR(32) NOT NULL COMMENT '被归档尝试的最终状态',
    provider_task_id VARCHAR(100) COMMENT '被归档的供应商任务标识',
    output_path VARCHAR(120) COMMENT '被归档尝试的托管文件名',
    error_message VARCHAR(255) COMMENT '被归档尝试的公开错误',
    started_at VARCHAR(30) NOT NULL COMMENT '本次尝试开始时间',
    finished_at VARCHAR(30) NOT NULL COMMENT '本次尝试最后状态更新时间',
    archived_at VARCHAR(30) NOT NULL COMMENT '归档时间',
    CONSTRAINT fk_sound_attempt_task FOREIGN KEY (task_id) REFERENCES sound_tasks(id),
    INDEX idx_sound_attempts_task (task_id, archived_at)
) COMMENT='声音任务失败尝试历史';
