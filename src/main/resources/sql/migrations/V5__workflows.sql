CREATE TABLE IF NOT EXISTS workflows (
    id VARCHAR(36) PRIMARY KEY COMMENT '工作流唯一标识',
    project_id VARCHAR(36) NOT NULL COMMENT '所属项目标识',
    name VARCHAR(255) NOT NULL COMMENT '工作流名称',
    schema_version INT NOT NULL COMMENT '工作流图格式版本',
    revision BIGINT NOT NULL COMMENT '工作流乐观锁版本',
    viewport_x DOUBLE NOT NULL COMMENT '视口横坐标',
    viewport_y DOUBLE NOT NULL COMMENT '视口纵坐标',
    viewport_zoom DOUBLE NOT NULL COMMENT '视口缩放比例',
    created_at VARCHAR(30) NOT NULL COMMENT '创建时间',
    updated_at VARCHAR(30) NOT NULL COMMENT '最后更新时间',
    CONSTRAINT fk_workflows_project FOREIGN KEY (project_id) REFERENCES projects(id)
) COMMENT='节点工作流';

CREATE TABLE IF NOT EXISTS workflow_nodes (
    id VARCHAR(36) PRIMARY KEY COMMENT '节点数据库主键',
    workflow_id VARCHAR(36) NOT NULL COMMENT '所属工作流标识',
    node_key VARCHAR(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '工作流内稳定的节点逻辑键',
    node_type VARCHAR(32) NOT NULL COMMENT '节点类型',
    title VARCHAR(255) NOT NULL COMMENT '节点标题',
    content LONGTEXT NOT NULL COMMENT '节点正文',
    position_x DOUBLE NOT NULL COMMENT '节点横坐标',
    position_y DOUBLE NOT NULL COMMENT '节点纵坐标',
    config_json LONGTEXT NOT NULL COMMENT '字段白名单校验后的节点配置',
    revision BIGINT NOT NULL COMMENT '节点输入版本',
    stale BOOLEAN NOT NULL COMMENT '既有输出是否失效',
    status VARCHAR(32) NOT NULL COMMENT '节点草稿或执行状态',
    output_type VARCHAR(32) NULL COMMENT '保留的最近输出类型',
    output_id VARCHAR(36) NULL COMMENT '保留的最近输出资源或任务标识',
    deleted BOOLEAN NOT NULL COMMENT '是否已从当前图中软删除',
    sort_order INT NOT NULL COMMENT '节点在输入图中的顺序',
    created_at VARCHAR(30) NOT NULL COMMENT '创建时间',
    updated_at VARCHAR(30) NOT NULL COMMENT '最后更新时间',
    CONSTRAINT fk_workflow_nodes_workflow FOREIGN KEY (workflow_id) REFERENCES workflows(id),
    CONSTRAINT uq_workflow_nodes_key UNIQUE (workflow_id, node_key)
) COMMENT='工作流节点及历史结果关联';

CREATE TABLE IF NOT EXISTS workflow_edges (
    id VARCHAR(36) PRIMARY KEY COMMENT '连线数据库主键',
    workflow_id VARCHAR(36) NOT NULL COMMENT '所属工作流标识',
    edge_key VARCHAR(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '工作流内稳定的连线逻辑键',
    source_key VARCHAR(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '来源节点逻辑键',
    target_key VARCHAR(80) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '目标节点逻辑键',
    source_handle VARCHAR(32) NOT NULL COMMENT '来源输出端口',
    target_handle VARCHAR(32) NOT NULL COMMENT '目标输入端口',
    deleted BOOLEAN NOT NULL COMMENT '是否已从当前图中软删除',
    sort_order INT NOT NULL COMMENT '连线在输入图中的顺序',
    created_at VARCHAR(30) NOT NULL COMMENT '创建时间',
    updated_at VARCHAR(30) NOT NULL COMMENT '最后更新时间',
    CONSTRAINT fk_workflow_edges_workflow FOREIGN KEY (workflow_id) REFERENCES workflows(id),
    CONSTRAINT fk_workflow_edges_source FOREIGN KEY (workflow_id, source_key)
        REFERENCES workflow_nodes(workflow_id, node_key),
    CONSTRAINT fk_workflow_edges_target FOREIGN KEY (workflow_id, target_key)
        REFERENCES workflow_nodes(workflow_id, node_key),
    CONSTRAINT uq_workflow_edges_key UNIQUE (workflow_id, edge_key)
) COMMENT='工作流端口连线';
