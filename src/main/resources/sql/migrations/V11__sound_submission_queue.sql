CREATE TABLE IF NOT EXISTS sound_queue_gates (
    gate_id VARCHAR(64) PRIMARY KEY NOT NULL COMMENT '声音供应商全局门闩标识',
    cooldown_until TIMESTAMP(6) NULL COMMENT '供应商并发限额冷却截止时间'
) COMMENT='声音供应商并发分配门闩';

INSERT INTO sound_queue_gates (gate_id, cooldown_until)
SELECT 'runninghub-sound', NULL
WHERE NOT EXISTS (
    SELECT 1 FROM sound_queue_gates WHERE gate_id = 'runninghub-sound'
);

CREATE TABLE IF NOT EXISTS sound_queue_states (
    task_id VARCHAR(32) PRIMARY KEY NOT NULL COMMENT '声音逻辑任务标识',
    holds_slot BOOLEAN NOT NULL DEFAULT FALSE COMMENT '是否持有供应商生成名额',
    retry_count INT NOT NULL DEFAULT 0 COMMENT '明确限额失败自动退避次数',
    next_attempt_at TIMESTAMP(6) NULL COMMENT '最早允许再次提交时间',
    CONSTRAINT fk_sound_queue_task FOREIGN KEY (task_id) REFERENCES sound_tasks(id)
) COMMENT='声音任务持久化名额与退避状态';
