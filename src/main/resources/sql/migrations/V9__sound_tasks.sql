CREATE TABLE IF NOT EXISTS project_voices (
    project_id VARCHAR(36) PRIMARY KEY NOT NULL COMMENT '所属项目标识',
    voices_json LONGTEXT NOT NULL COMMENT '角色声音数组快照',
    updated_at VARCHAR(30) NOT NULL COMMENT '最后更新时间',
    CONSTRAINT fk_project_voices_project FOREIGN KEY (project_id) REFERENCES projects(id)
) COMMENT='项目角色声音设置';

CREATE TABLE IF NOT EXISTS workflow_sound_plans (
    workflow_id VARCHAR(36) PRIMARY KEY NOT NULL COMMENT '所属工作流标识',
    revision BIGINT NOT NULL COMMENT '独立声音版本',
    plan_json LONGTEXT NOT NULL COMMENT '声音计划完整快照',
    updated_at VARCHAR(30) NOT NULL COMMENT '最后更新时间',
    CONSTRAINT fk_sound_plan_workflow FOREIGN KEY (workflow_id) REFERENCES workflows(id)
) COMMENT='工作流独立声音计划';

CREATE TABLE IF NOT EXISTS sound_executions (
    id VARCHAR(32) PRIMARY KEY NOT NULL COMMENT '声音批次标识',
    workflow_id VARCHAR(36) NOT NULL COMMENT '所属工作流标识',
    project_id VARCHAR(36) NOT NULL COMMENT '所属项目标识',
    request_id VARCHAR(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '幂等请求标识',
    request_json LONGTEXT NOT NULL COMMENT '幂等参数快照',
    plan_json LONGTEXT NOT NULL COMMENT '冻结声音计划快照',
    status VARCHAR(32) NOT NULL COMMENT '批次执行状态',
    output_path VARCHAR(120) COMMENT '成功成片文件名',
    error_message VARCHAR(255) COMMENT '公开中文错误',
    created_at VARCHAR(30) NOT NULL COMMENT '创建时间',
    updated_at VARCHAR(30) NOT NULL COMMENT '最后更新时间',
    CONSTRAINT uq_sound_execution_request UNIQUE (workflow_id, request_id),
    CONSTRAINT fk_sound_execution_workflow FOREIGN KEY (workflow_id) REFERENCES workflows(id),
    CONSTRAINT fk_sound_execution_project FOREIGN KEY (project_id) REFERENCES projects(id)
) COMMENT='声音执行批次冻结快照';

CREATE TABLE IF NOT EXISTS sound_tasks (
    id VARCHAR(32) PRIMARY KEY NOT NULL COMMENT '声音任务标识',
    execution_id VARCHAR(32) NOT NULL COMMENT '所属声音批次',
    project_id VARCHAR(36) NOT NULL COMMENT '所属项目标识',
    task_key VARCHAR(160) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '批次内逻辑键',
    type VARCHAR(32) NOT NULL COMMENT '对白音效配乐混音或成片类型',
    status VARCHAR(32) NOT NULL COMMENT '任务执行状态',
    text LONGTEXT COMMENT '公开文本提示词',
    parameters_json LONGTEXT NOT NULL COMMENT '不可变模型及混音参数',
    dependencies_json LONGTEXT NOT NULL COMMENT '有序依赖任务标识',
    fingerprint VARCHAR(64) NOT NULL COMMENT '成功内容复用指纹',
    provider_task_id VARCHAR(100) COMMENT '已提交供应商任务标识',
    output_path VARCHAR(120) COMMENT '成功托管文件名',
    error_message VARCHAR(255) COMMENT '公开中文错误',
    reused BOOLEAN NOT NULL COMMENT '是否复用成功结果',
    retryable BOOLEAN NOT NULL COMMENT '失败是否允许明确重发',
    claim_token VARCHAR(32) COMMENT '单任务认领令牌',
    claimed_at VARCHAR(30) COMMENT '任务认领时间',
    sort_order INT NOT NULL COMMENT '拓扑执行顺序',
    created_at VARCHAR(30) NOT NULL COMMENT '创建时间',
    updated_at VARCHAR(30) NOT NULL COMMENT '最后更新时间',
    CONSTRAINT uq_sound_task_key UNIQUE (execution_id, task_key),
    CONSTRAINT fk_sound_task_execution FOREIGN KEY (execution_id) REFERENCES sound_executions(id),
    INDEX idx_sound_tasks_pending (status, sort_order),
    INDEX idx_sound_tasks_reuse (project_id, fingerprint, status)
) COMMENT='声音任务参数依赖及状态';
