package com.ai168.vedio.service;

import com.ai168.vedio.dto.SoundClip;
import com.ai168.vedio.dto.SoundLine;
import com.ai168.vedio.dto.SoundPlan;
import com.ai168.vedio.dto.SoundVoice;
import com.ai168.vedio.entity.Workflow;
import com.ai168.vedio.entity.WorkflowNode;
import com.ai168.vedio.mapper.WorkflowEdgeMapper;
import com.ai168.vedio.mapper.WorkflowNodeMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** 从已选视频对应的分镜正文提取可人工校对的声音草案。 */
@Component
public class SoundPlanExtractor {
    private static final Pattern SECTION = Pattern.compile("【([^】]+)】");
    private static final Pattern DIALOGUE = Pattern.compile(
            "([0-9]+(?:\\.[0-9]+)?)\\s*[—–－-]\\s*([0-9]+(?:\\.[0-9]+)?)\\s*秒([^“\\n]*)“([^”]+)”");
    private static final Pattern COPY = Pattern.compile("复制镜(?:头)?\\s*(\\d+)");
    private final WorkflowNodeMapper nodes;
    private final WorkflowEdgeMapper edges;
    private final ObjectMapper json;
    private final SoundPlanValidator validator;

    public SoundPlanExtractor(
            WorkflowNodeMapper nodes,
            WorkflowEdgeMapper edges,
            ObjectMapper json,
            SoundPlanValidator validator) {
        this.nodes = nodes;
        this.edges = edges;
        this.json = json;
        this.validator = validator;
    }

    public SoundPlan extract(Workflow workflow, List<SoundVoice> savedVoices) {
        List<WorkflowNode> graph = nodes.selectByWorkflowId(workflow.getId());
        Map<String, WorkflowNode> byKey = new LinkedHashMap<>();
        graph.forEach(node -> byKey.put(node.getNodeKey(), node));
        Map<String, SoundVoice> voices = new LinkedHashMap<>();
        savedVoices.forEach(voice -> voices.put(voice.key(), voice));
        for (WorkflowNode node : graph) {
            if ("CHARACTER".equals(node.getType()) && !voices.containsKey(node.getNodeKey())) {
                voices.put(node.getNodeKey(), new SoundVoice(node.getNodeKey(), roleName(node.getTitle()),
                        defaultVoice(node.getContent(), voices), 1.0));
            }
        }
        List<String> issues = new ArrayList<>();
        List<SoundClip> clips = new ArrayList<>();
        Map<String, String> prompts = new LinkedHashMap<>();
        for (WorkflowNode video : graph) {
            if (!"VIDEO".equals(video.getType()) || video.getOutputId() == null) {
                continue;
            }
            WorkflowNode shot = edges.selectByWorkflowId(workflow.getId()).stream()
                    .filter(edge -> edge.getTargetKey().equals(video.getNodeKey()))
                    .map(edge -> byKey.get(edge.getSourceKey()))
                    .filter(node -> node != null && "SHOT".equals(node.getType()))
                    .findFirst().orElse(null);
            if (shot == null) {
                issues.add(video.getTitle() + "：缺少分镜上下文，请核对");
                continue;
            }
            try {
                JsonNode config = json.readTree(shot.getConfigJson());
                String prompt = config.path("videoPrompt").asText(shot.getContent());
                prompts.put(video.getNodeKey(), prompt);
                double duration = validator.videoDuration(workflow, video.getNodeKey(), video.getOutputId());
                List<SoundLine> lines = parseLines(video.getNodeKey(), section(prompt, "对白"), voices, issues);
                clips.add(new SoundClip(video.getNodeKey(), video.getOutputId(),
                        config.path("shotNumber").asInt(clips.size() + 1), duration,
                        lines, section(prompt, "声音"), 0.6));
            } catch (Exception exception) {
                issues.add(video.getTitle() + "：视频文件或分镜配置不可用，请核对");
            }
        }
        clips.sort(Comparator.comparing(SoundClip::shotNumber));
        List<SoundClip> referenced = new ArrayList<>();
        for (SoundClip clip : clips) {
            Matcher copy = COPY.matcher(prompts.getOrDefault(clip.videoNodeKey(), ""));
            if (copy.find() && !clip.lines().isEmpty()) {
                int number = Integer.parseInt(copy.group(1));
                SoundClip source = clips.stream().filter(item -> item.shotNumber() == number).findFirst().orElse(null);
                if (source != null && !source.lines().isEmpty()) {
                    SoundLine last = source.lines().get(source.lines().size() - 1);
                    if (clip.lines().stream().noneMatch(line -> line.text().equals(last.text()))) {
                        issues.add("镜头" + clip.shotNumber() + "：复制指令未匹配来源末句，请核对台词");
                    }
                    List<SoundLine> lines = clip.lines().stream().map(line -> line.text().equals(last.text())
                            ? new SoundLine(line.key(), last.roleKey(), line.text(), line.startSeconds(),
                                    line.endSeconds(), last.key(), line.telephone(), line.emotion())
                            : line).toList();
                    clip = new SoundClip(clip.videoNodeKey(), clip.videoTaskId(), clip.shotNumber(),
                            clip.durationSeconds(), lines, clip.effectsPrompt(), clip.effectsVolume());
                } else {
                    issues.add("镜头" + clip.shotNumber() + "：复制台词的来源镜头不可用");
                }
            }
            referenced.add(clip);
        }
        return new SoundPlan(workflow.getId(), workflow.getRevision(), 0L,
                List.copyOf(voices.values()), referenced, "", 0.25, issues);
    }

    public List<SoundLine> parseLines(
            String videoKey,
            String text,
            Map<String, SoundVoice> voices,
            List<String> issues) {
        List<SoundLine> lines = new ArrayList<>();
        Matcher matcher = DIALOGUE.matcher(text);
        StringBuilder unmatched = new StringBuilder();
        int consumed = 0;
        while (matcher.find()) {
            unmatched.append(text, consumed, matcher.start());
            consumed = matcher.end();
            String roleText = matcher.group(3);
            SoundVoice voice = voices.values().stream()
                    .filter(item -> roleText.contains(item.name()))
                    .max(Comparator.comparingInt(item -> item.name().length())).orElse(null);
            if (voice == null) {
                String name = roleText.replaceAll("[｜|：:，,（）()]", " ").trim().split("\\s+")[0];
                if (name.isBlank()) {
                    issues.add(videoKey + "：对白角色无法识别，请核对");
                    continue;
                }
                String key = "voice-" + Integer.toHexString(name.hashCode());
                voice = voices.computeIfAbsent(key, ignored -> new SoundVoice(key, name,
                        SoundVoiceCatalog.voiceIds().get(voices.size() % SoundVoiceCatalog.voiceIds().size()), 1.0));
                issues.add(videoKey + "：新增识别角色“" + name + "”，请核对音色");
            }
            lines.add(new SoundLine(videoKey + "-line-" + (lines.size() + 1), voice.key(),
                    matcher.group(4), Double.parseDouble(matcher.group(1)), Double.parseDouble(matcher.group(2)),
                    null, roleText.contains("电话") || roleText.contains("通话") || roleText.contains("手机"), "neutral"));
        }
        unmatched.append(text, consumed, text.length());
        if (!unmatched.toString().replaceAll("[\\s，,。；;｜|]", "").isEmpty()) {
            issues.add(videoKey + "：部分对白时间窗或角色未识别，请手动核对并填写");
        }
        return lines;
    }

    private String section(String prompt, String prefix) {
        Matcher matcher = SECTION.matcher(prompt);
        int start = -1;
        while (matcher.find()) {
            if (start >= 0) {
                return prompt.substring(start, matcher.start()).trim();
            }
            if (matcher.group(1).startsWith(prefix)) {
                start = matcher.end();
            }
        }
        return start < 0 ? "" : prompt.substring(start).trim();
    }

    private String roleName(String title) {
        String[] pieces = title.split("[｜|]");
        if (pieces.length > 1 && pieces[0].trim().equals("角色")) {
            return pieces[1].trim();
        }
        return pieces[0].trim();
    }

    private String defaultVoice(String description, Map<String, SoundVoice> voices) {
        List<String> candidates = description != null && description.contains("男性")
                ? List.of("Casual_Guy", "Patient_Man", "Deep_Voice_Man", "Determined_Man",
                        "Imposing_Manner", "Elegant_Man", "Young_Knight", "Decent_Boy")
                : description != null && description.contains("女性")
                        ? List.of("Calm_Woman", "Wise_Woman", "Lively_Girl", "Inspirational_girl",
                                "Lovely_Girl", "Abbess", "Sweet_Girl_2", "Exuberant_Girl")
                        : SoundVoiceCatalog.voiceIds();
        return candidates.stream().filter(id -> voices.values().stream().noneMatch(voice -> id.equals(voice.voiceId())))
                .findFirst().orElse(SoundVoiceCatalog.voiceIds().get(voices.size() % SoundVoiceCatalog.voiceIds().size()));
    }
}
