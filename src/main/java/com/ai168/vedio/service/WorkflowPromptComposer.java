package com.ai168.vedio.service;

import com.ai168.vedio.dto.WorkflowNodeView;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** 按稳定依赖顺序只收集一次文本上下文，不调用文本模型或截断提示词。 */
@Component
public class WorkflowPromptComposer {
    private static final Set<String> TEXT_TYPES = Set.of("BRIEF", "CHARACTER", "STORY", "BACKGROUND", "ART_STYLE");
    private static final Map<String, String> LABELS = Map.of(
            "BRIEF", "需求", "CHARACTER", "人物", "STORY", "剧情", "BACKGROUND", "背景", "ART_STYLE", "美术风格");

    public String compose(WorkflowSnapshotGraph graph, WorkflowNodeView target) {
        List<String> sections = new ArrayList<>();
        Set<String> currentShots = graph.contextShots(target.id()).stream()
                .map(WorkflowNodeView::id)
                .collect(Collectors.toSet());
        for (WorkflowNodeView node : graph.contextAncestors(target.id())) {
            if (TEXT_TYPES.contains(node.type()) && !node.content().isBlank()) {
                sections.add(LABELS.get(node.type()) + "：\n" + node.content().trim());
            }
            if (currentShots.contains(node.id())) {
                String field = "IMAGE".equals(target.type()) ? "visualDescription" : "videoPrompt";
                Object description = node.config().get(field);
                if (description instanceof String text && !text.isBlank()) {
                    sections.add(("IMAGE".equals(target.type()) ? "分镜画面" : "分镜动作") + "：\n" + text.trim());
                }
                if (!node.content().isBlank()) {
                    sections.add("分镜说明：\n" + node.content().trim());
                }
            }
        }
        if (!target.content().isBlank()) {
            sections.add("补充要求：\n" + target.content().trim());
        }
        return String.join("\n\n", sections);
    }
}
