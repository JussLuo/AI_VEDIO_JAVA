package com.ai168.vedio.dto;

/** 执行创建时锁定的逻辑分镜及内容，调度时不重新读取画布。 */
public record WorkflowShotInput(
        String nodeKey,
        Integer shotNumber,
        String visualDescription,
        String videoPrompt,
        Integer durationSeconds) {
}
