CREATE TABLE IF NOT EXISTS video_task_parameters (
    task_id VARCHAR(36) PRIMARY KEY COMMENT '关联视频任务标识',
    last_frame_asset_id VARCHAR(36) NULL COMMENT '可选尾帧素材标识',
    reference_asset_id VARCHAR(36) NULL COMMENT '可选参考图素材标识',
    model VARCHAR(32) NOT NULL COMMENT 'Replicate 模型简称',
    prompt TEXT NOT NULL COMMENT '本次生成的提示词快照',
    duration_seconds INT NOT NULL COMMENT '本次生成时长，单位秒',
    resolution VARCHAR(16) NOT NULL COMMENT '视频分辨率',
    aspect_ratio VARCHAR(16) NOT NULL COMMENT '视频画幅比例',
    generate_audio BOOLEAN NOT NULL COMMENT '是否生成同步音频',
    seed BIGINT NULL COMMENT '可选随机种子',
    CONSTRAINT fk_video_task_parameters_task FOREIGN KEY (task_id) REFERENCES video_tasks(id),
    CONSTRAINT fk_video_task_parameters_last_frame FOREIGN KEY (last_frame_asset_id) REFERENCES assets(id),
    CONSTRAINT fk_video_task_parameters_reference FOREIGN KEY (reference_asset_id) REFERENCES assets(id)
) COMMENT='视频任务生成参数快照';
