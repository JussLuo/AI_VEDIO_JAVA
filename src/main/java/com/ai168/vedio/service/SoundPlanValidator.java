package com.ai168.vedio.service;

import com.ai168.vedio.dto.SoundClip;
import com.ai168.vedio.dto.SoundLine;
import com.ai168.vedio.dto.SoundPlan;
import com.ai168.vedio.dto.SoundVoice;
import com.ai168.vedio.entity.VideoTask;
import com.ai168.vedio.entity.Workflow;
import com.ai168.vedio.entity.WorkflowNode;
import com.ai168.vedio.mapper.ScriptMapper;
import com.ai168.vedio.mapper.ShotMapper;
import com.ai168.vedio.mapper.VideoTaskMapper;
import com.ai168.vedio.mapper.WorkflowNodeMapper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** 验证声音计划的有限数值、角色引用和真实视频资源归属。 */
@Component
public class SoundPlanValidator {
    private static final Set<String> EMOTIONS = Set.of(
            "neutral", "happy", "sad", "angry", "fearful", "disgusted", "surprised");
    private final WorkflowNodeMapper nodes;
    private final VideoTaskMapper videos;
    private final ShotMapper shots;
    private final ScriptMapper scripts;
    private final VideoFileStorage storage;
    private final AudioMixer mixer;

    public SoundPlanValidator(
            WorkflowNodeMapper nodes,
            VideoTaskMapper videos,
            ShotMapper shots,
            ScriptMapper scripts,
            VideoFileStorage storage,
            AudioMixer mixer) {
        this.nodes = nodes;
        this.videos = videos;
        this.shots = shots;
        this.scripts = scripts;
        this.storage = storage;
        this.mixer = mixer;
    }

    public void validate(Workflow workflow, SoundPlan plan) {
        validate(workflow, plan, null);
    }

    public void validateSelected(Workflow workflow, SoundPlan plan, List<String> selected) {
        validate(workflow, plan, new HashSet<>(selected));
    }

    private void validate(Workflow workflow, SoundPlan plan, Set<String> selected) {
        require(plan != null && workflow.getId().equals(plan.workflowId()), "声音计划不属于此工作流");
        require(plan.revision() != null && plan.revision() >= 0, "声音计划版本无效");
        if (!workflow.getRevision().equals(plan.workflowRevision())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "工作流已修改，请重新读取声音计划并核对");
        }
        validateVoices(plan.voices());
        require(plan.clips() != null && plan.clips().size() <= 100, "声音计划最多支持100个镜头");
        require(plan.musicPrompt() != null && plan.musicPrompt().length() <= 2000, "配乐提示词最多2000字");
        volume(plan.musicVolume());
        Set<String> roles = new HashSet<>();
        plan.voices().forEach(voice -> roles.add(voice.key()));
        Map<String, SoundLine> lines = new HashMap<>();
        Set<String> videoKeys = new HashSet<>();
        List<String> timelineErrors = new ArrayList<>();
        for (SoundClip clip : plan.clips()) {
            require(clip != null && clip.videoNodeKey() != null && videoKeys.add(clip.videoNodeKey()), "镜头键不能重复");
            require(clip.shotNumber() != null && clip.shotNumber() > 0, "镜头序号必须为正整数");
            require(finite(clip.durationSeconds()) && clip.durationSeconds() > 0, "视频计划时长必须为有限正数");
            double actual = selected == null || selected.contains(clip.videoNodeKey())
                    ? videoDuration(workflow, clip.videoNodeKey(), clip.videoTaskId()) : clip.durationSeconds();
            require(finite(clip.durationSeconds()) && Math.abs(actual - clip.durationSeconds()) <= 0.1,
                    "声音计划时长与真实视频不一致，请重新读取");
            require(clip.effectsPrompt() != null && clip.effectsPrompt().length() <= 2800, "音效提示词最多2800字");
            volume(clip.effectsVolume());
            require(clip.lines() != null && clip.lines().size() <= 62, "每镜对白最多62句且列表不能为空值");
            int lineNumber = 0;
            for (SoundLine line : clip.lines()) {
                lineNumber++;
                require(line != null && nonblank(line.key()) && lines.putIfAbsent(line.key(), line) == null,
                        "对白键不能为空或重复");
                require(roles.contains(line.roleKey()), "对白必须关联计划内角色");
                require(nonblank(line.text()) && line.text().length() <= 4000, "对白文本不能为空且最多4000字");
                if (!finite(line.startSeconds()) || !finite(line.endSeconds()) || line.startSeconds() < 0
                        || line.startSeconds() >= line.endSeconds() || line.endSeconds() > actual + 0.001) {
                    timelineErrors.add(timelineError(clip, line, lineNumber, actual));
                }
                require(line.telephone() != null && EMOTIONS.contains(line.emotion()), "对白电话标记或情绪无效");
            }
        }
        if (!timelineErrors.isEmpty()) {
            String message = "对白时间必须满足0≤开始<结束≤真实视频时长，共" + timelineErrors.size() + "处：\n"
                    + String.join("\n", timelineErrors.stream().limit(10).toList());
            if (timelineErrors.size() > 10) {
                message += "\n仅显示前10处，请修正后重新校验。";
            }
            throw bad(message);
        }
        for (SoundLine line : lines.values()) {
            Set<String> visited = new HashSet<>();
            SoundLine current = line;
            while (nonblank(current.sourceLineKey())) {
                require(visited.add(current.key()), "对白音频引用不能形成环");
                SoundLine source = lines.get(current.sourceLineKey());
                require(source != null, "对白引用的来源不存在");
                require(source.text().equals(current.text()) && source.roleKey().equals(current.roleKey())
                        && source.emotion().equals(current.emotion()), "引用对白必须保持来源文本、角色与情绪");
                current = source;
            }
        }
    }

    public void validateVoices(List<SoundVoice> voices) {
        require(voices != null && voices.size() <= 100, "角色声音列表无效");
        Set<String> keys = new HashSet<>();
        Set<String> names = new HashSet<>();
        for (SoundVoice voice : voices) {
            require(voice != null && nonblank(voice.key()) && voice.key().length() <= 80
                    && keys.add(voice.key()) && nonblank(voice.name()) && names.add(voice.name().trim()),
                    "角色键与名称必须唯一且不能为空");
            require(SoundVoiceCatalog.voiceIds().contains(voice.voiceId()), "请选择官方支持的角色音色");
            require(finite(voice.speed()) && voice.speed() >= 0.5 && voice.speed() <= 2.0, "角色语速范围为0.5至2.0");
        }
    }

    public double videoDuration(Workflow workflow, String nodeKey, String taskId) {
        WorkflowNode node = nodes.selectByWorkflowId(workflow.getId()).stream()
                .filter(item -> item.getNodeKey().equals(nodeKey) && "VIDEO".equals(item.getType()))
                .findFirst().orElseThrow(() -> bad("所选视频节点不属于此工作流"));
        require(taskId != null && taskId.equals(node.getOutputId()) && "VIDEO".equals(node.getOutputType())
                && "SUCCEEDED".equals(node.getStatus()) && !Boolean.TRUE.equals(node.getStale()),
                "声音只能使用当前已选用且有效的视频结果");
        VideoTask task = videos.selectById(taskId).orElseThrow(() -> bad("视频任务不存在"));
        require("SUCCEEDED".equals(task.getStatus()), "视频任务尚未成功");
        String projectId = shots.selectById(task.getShotId()).flatMap(shot -> scripts.selectById(shot.getScriptId()))
                .map(script -> script.getProjectId()).orElse(null);
        require(workflow.getProjectId().equals(projectId), "视频资源不属于此项目");
        try {
            double result = mixer.duration(storage.pathFor(task.getOutputPath()));
            require(Double.isFinite(result) && result > 0, "视频真实时长无效");
            return result;
        } catch (ResponseStatusException exception) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "视频文件不存在或路径无效");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "读取视频时长已中断");
        } catch (java.io.IOException | RuntimeException exception) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "无法读取视频真实时长");
        }
    }

    private void volume(Double volume) {
        require(finite(volume) && volume >= 0 && volume <= 2, "声音音量范围为0至2");
    }

    private String timelineError(
            SoundClip clip,
            SoundLine line,
            int lineNumber,
            double actual) {
        String text = line.text().replaceAll("\\s+", " ");
        String summary = text.length() > 24 ? text.substring(0, 24) + "…" : text;
        return "镜头" + clip.shotNumber() + "，第" + lineNumber + "句「" + summary + "」：开始"
                + line.startSeconds() + "秒，结束" + line.endSeconds() + "秒；视频实际时长" + actual + "秒。";
    }

    private boolean finite(Double value) {
        return value != null && Double.isFinite(value);
    }

    private boolean nonblank(String value) {
        return value != null && !value.isBlank();
    }

    private void require(boolean condition, String message) {
        if (!condition) {
            throw bad(message);
        }
    }

    private ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
