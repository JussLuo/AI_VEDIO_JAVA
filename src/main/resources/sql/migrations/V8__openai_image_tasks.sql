-- 图片提供商及 OpenAI 参数快照；历史任务默认保留 Replicate。
SET @image_provider_sql = (
    SELECT IF(
        COUNT(*) = 0,
        CONCAT(
            'ALTER TABLE image_tasks ADD COLUMN provider VARCHAR(16) NOT NULL DEFAULT ''replicate'' ',
            'COMMENT ''创建时确定的图片提供商'''
        ),
        'SELECT 1'
    )
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'image_tasks'
      AND COLUMN_NAME = 'provider'
);
PREPARE image_provider_statement FROM @image_provider_sql;
EXECUTE image_provider_statement;
DEALLOCATE PREPARE image_provider_statement;

SET @image_size_sql = (
    SELECT IF(
        COUNT(*) = 0,
        'ALTER TABLE image_tasks ADD COLUMN image_size VARCHAR(32) NULL COMMENT ''OpenAI 图片实际像素尺寸快照''',
        'SELECT 1'
    )
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'image_tasks'
      AND COLUMN_NAME = 'image_size'
);
PREPARE image_size_statement FROM @image_size_sql;
EXECUTE image_size_statement;
DEALLOCATE PREPARE image_size_statement;

SET @image_quality_sql = (
    SELECT IF(
        COUNT(*) = 0,
        'ALTER TABLE image_tasks ADD COLUMN image_quality VARCHAR(16) NULL COMMENT ''OpenAI 图片生成质量快照''',
        'SELECT 1'
    )
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'image_tasks'
      AND COLUMN_NAME = 'image_quality'
);
PREPARE image_quality_statement FROM @image_quality_sql;
EXECUTE image_quality_statement;
DEALLOCATE PREPARE image_quality_statement;

ALTER TABLE image_tasks
    MODIFY COLUMN model VARCHAR(128) NOT NULL COMMENT '创建时确定的图片模型名称';
