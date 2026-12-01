package com.ai168.vedio.dto;

import java.util.List;
import java.util.Map;

/** 单个生成步骤的可审核预览，输入资源为本机托管资源标识。 */
public record WorkflowExecutionStepView(
        String nodeKey,
        String title,
        String type,
        String model,
        String summary,
        boolean reusable,
        String blockedReason,
        List<String> dependsOn,
        String prompt,
        List<WorkflowInputReference> inputs,
        /** 与任务快照一致的已解析生成参数，不包含密钥和外部地址。 */
        Map<String, Object> parameters,
        /** 完整提示词字符数，与输入快照使用相同的计数方式。 */
        int promptLength,
        /** 该模型的最小长度；复用和成片步骤为零。 */
        int promptMinLength,
        /** 该模型的最大长度；复用和成片步骤为零。 */
        int promptMaxLength) {

    /** 固定已审查的参数，避免后续修改影响预览内容。 */
    public WorkflowExecutionStepView {
        parameters = Map.copyOf(parameters);
    }
}
