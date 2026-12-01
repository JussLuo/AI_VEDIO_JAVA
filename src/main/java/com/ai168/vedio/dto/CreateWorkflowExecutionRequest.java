package com.ai168.vedio.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.util.List;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 预览或创建工作流执行批次的明确选择与版本条件。 */
public record CreateWorkflowExecutionRequest(
        @JsonDeserialize(using = ExactLongDeserializer.class)
        Long expectedRevision,
        @JsonDeserialize(contentUsing = ExactStringDeserializer.class)
        List<String> nodeKeys,
        Boolean includeDependencies,
        @JsonDeserialize(using = ExactStringDeserializer.class)
        String requestId,
        /** 本次确认中编辑的完整提示词，键为待生成节点的逻辑键。 */
        @JsonDeserialize(contentUsing = ExactStringDeserializer.class)
        Map<String, String> promptOverrides) {

    /** 固定本次确认文本，保留原文和空值供规划入口明确校验。 */
    public CreateWorkflowExecutionRequest {
        promptOverrides = promptOverrides == null ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(promptOverrides));
    }

    /** 未编辑提示词的现有调用继续使用自动拼接内容。 */
    public CreateWorkflowExecutionRequest(
            Long expectedRevision,
            List<String> nodeKeys,
            Boolean includeDependencies,
            String requestId) {
        this(expectedRevision, nodeKeys, includeDependencies, requestId, Map.of());
    }
}
