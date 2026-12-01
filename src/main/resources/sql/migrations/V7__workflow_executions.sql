CREATE TABLE IF NOT EXISTS workflow_scripts (
    workflow_id VARCHAR(36) PRIMARY KEY COMMENT '工作流唯一标识',
    script_id VARCHAR(36) NOT NULL COMMENT '执行时创建的关联剧本标识',
    created_at VARCHAR(30) NOT NULL COMMENT '绑定创建时间',
    CONSTRAINT fk_workflow_scripts_workflow FOREIGN KEY (workflow_id) REFERENCES workflows(id),
    CONSTRAINT fk_workflow_scripts_script FOREIGN KEY (script_id) REFERENCES scripts(id),
    CONSTRAINT uq_workflow_scripts_script UNIQUE (script_id)
) COMMENT='工作流与历史剧本的稳定绑定';

CREATE TABLE IF NOT EXISTS workflow_executions (
    id VARCHAR(36) PRIMARY KEY COMMENT '执行批次唯一标识',
    workflow_id VARCHAR(36) NOT NULL COMMENT '所属工作流标识',
    project_id VARCHAR(36) NOT NULL COMMENT '所属项目标识快照',
    workflow_revision BIGINT NOT NULL COMMENT '创建时的工作流输入版本',
    request_id VARCHAR(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '用户提供的幂等请求标识',
    status VARCHAR(32) NOT NULL COMMENT '持久化批次执行状态',
    graph_snapshot_json LONGTEXT NOT NULL COMMENT '创建时的完整画布快照',
    created_at VARCHAR(30) NOT NULL COMMENT '创建时间',
    updated_at VARCHAR(30) NOT NULL COMMENT '最后状态更新时间',
    CONSTRAINT fk_workflow_executions_workflow FOREIGN KEY (workflow_id) REFERENCES workflows(id),
    CONSTRAINT fk_workflow_executions_project FOREIGN KEY (project_id) REFERENCES projects(id),
    CONSTRAINT uq_workflow_executions_request UNIQUE (workflow_id, request_id),
    INDEX idx_workflow_executions_pending (status, created_at)
) COMMENT='工作流执行批次及不可变图快照';

CREATE TABLE IF NOT EXISTS workflow_node_executions (
    id VARCHAR(36) PRIMARY KEY COMMENT '节点执行唯一标识',
    execution_id VARCHAR(36) NOT NULL COMMENT '所属执行批次标识',
    workflow_id VARCHAR(36) NOT NULL COMMENT '所属工作流标识',
    node_key VARCHAR(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '创建时的节点逻辑键',
    node_type VARCHAR(32) NOT NULL COMMENT '创建时的节点类型',
    node_revision BIGINT NOT NULL COMMENT '创建时的节点输入版本',
    title VARCHAR(255) NOT NULL COMMENT '创建时的节点标题',
    status VARCHAR(32) NOT NULL COMMENT '持久化节点执行状态',
    input_snapshot_json LONGTEXT NOT NULL COMMENT '最终提示词参数和来源结果的不可变快照',
    task_type VARCHAR(32) NULL COMMENT '已绑定的底层任务类型',
    task_id VARCHAR(36) NULL COMMENT '已绑定的底层任务标识',
    output_type VARCHAR(32) NULL COMMENT '成功或复用输出类型',
    output_id VARCHAR(36) NULL COMMENT '成功或复用输出资源标识',
    error_message VARCHAR(255) NULL COMMENT '可公开的中文失败或待核对原因',
    sort_order INT NOT NULL COMMENT '拓扑执行顺序',
    created_at VARCHAR(30) NOT NULL COMMENT '创建时间',
    updated_at VARCHAR(30) NOT NULL COMMENT '最后状态更新时间',
    CONSTRAINT fk_workflow_node_executions_execution FOREIGN KEY (execution_id) REFERENCES workflow_executions(id),
    CONSTRAINT fk_workflow_node_executions_workflow FOREIGN KEY (workflow_id) REFERENCES workflows(id),
    CONSTRAINT uq_workflow_node_executions_key UNIQUE (execution_id, node_key),
    INDEX idx_workflow_node_executions_active (workflow_id, node_key, status)
) COMMENT='节点执行输入快照与底层任务引用';
