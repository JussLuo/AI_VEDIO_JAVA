package com.ai168.vedio.service;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import com.ai168.vedio.dto.SoundClip;
import com.ai168.vedio.dto.SoundLine;
import com.ai168.vedio.dto.SoundPlan;
import com.ai168.vedio.dto.SoundVoice;
import com.ai168.vedio.entity.SoundTask;
import com.ai168.vedio.mapper.SoundMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** 将冻结计划转成对白、音效、配乐、逐镜混音与成片依赖图。 */
@Component
public class SoundTaskPlanner {
    private final SoundMapper mapper;
    private final SoundJson json;
    private final AudioFileStorage storage;

    public SoundTaskPlanner(SoundMapper mapper, SoundJson json, AudioFileStorage storage) {
        this.mapper = mapper;
        this.json = json;
        this.storage = storage;
    }

    public List<SoundTask> plan(
            String projectId,
            String executionId,
            SoundPlan plan,
            List<String> selected) {
        Map<String, SoundTask> tasks = new LinkedHashMap<>();
        Map<String, SoundLine> lines = new LinkedHashMap<>();
        Map<String, SoundVoice> voices = new LinkedHashMap<>();
        plan.voices().forEach(voice -> voices.put(voice.key(), voice));
        plan.clips().forEach(clip -> clip.lines().forEach(line -> lines.put(line.key(), line)));
        List<SoundClip> clips = plan.clips().stream()
                .filter(clip -> selected.contains(clip.videoNodeKey()))
                .sorted(Comparator.comparing(SoundClip::shotNumber)).toList();
        SoundTask music = null;
        if (!plan.musicPrompt().isBlank()) {
            music = task(projectId, executionId, "music", "MUSIC", plan.musicPrompt(), Map.of(
                    "text", plan.musicPrompt(), "durationSeconds",
                    Math.min(240, clips.stream().mapToDouble(SoundClip::durationSeconds).sum())), List.of(), tasks.size());
            tasks.put(music.getTaskKey(), music);
        }
        List<String> mixed = new ArrayList<>();
        for (SoundClip clip : clips) {
            List<String> dependencies = new ArrayList<>();
            List<Map<String, Object>> tracks = new ArrayList<>();
            for (SoundLine line : clip.lines()) {
                SoundTask dialogue = dialogue(projectId, executionId, line, lines, voices, tasks);
                dependencies.add(dialogue.getId());
                tracks.add(Map.of("taskId", dialogue.getId(), "type", "DIALOGUE",
                        "startSeconds", line.startSeconds(), "endSeconds", line.endSeconds(),
                        "volume", 1.0, "telephone", line.telephone(), "loop", false));
            }
            if (!clip.effectsPrompt().isBlank()) {
                SoundTask effect = task(projectId, executionId, "effect:" + clip.videoNodeKey(), "EFFECT",
                        clip.effectsPrompt(), Map.of("text", clip.effectsPrompt(),
                                "durationSeconds", clip.durationSeconds()), List.of(), tasks.size());
                tasks.put(effect.getTaskKey(), effect);
                dependencies.add(effect.getId());
                tracks.add(track(effect, clip, clip.effectsVolume()));
            }
            if (music != null) {
                dependencies.add(music.getId());
                tracks.add(track(music, clip, plan.musicVolume()));
            }
            SoundTask mix = task(projectId, executionId, "mix:" + clip.videoNodeKey(), "MIX", "",
                    Map.of("videoTaskId", clip.videoTaskId(), "durationSeconds", clip.durationSeconds(),
                            "tracks", tracks), dependencies, tasks.size());
            tasks.put(mix.getTaskKey(), mix);
            mixed.add(mix.getId());
        }
        SoundTask finalTask = task(projectId, executionId, "final", "FINAL", "",
                Map.of("mixedTaskIds", mixed), mixed, tasks.size());
        tasks.put(finalTask.getTaskKey(), finalTask);
        return List.copyOf(tasks.values());
    }

    private SoundTask dialogue(
            String projectId,
            String executionId,
            SoundLine line,
            Map<String, SoundLine> lines,
            Map<String, SoundVoice> voices,
            Map<String, SoundTask> tasks) {
        if (line.sourceLineKey() != null && !line.sourceLineKey().isBlank()) {
            return dialogue(projectId, executionId, lines.get(line.sourceLineKey()), lines, voices, tasks);
        }
        String taskKey = "dialogue:" + line.key();
        SoundTask existing = tasks.get(taskKey);
        if (existing != null) {
            return existing;
        }
        SoundVoice voice = voices.get(line.roleKey());
        SoundTask task = task(projectId, executionId, taskKey, "DIALOGUE", line.text(),
                Map.of("text", line.text(), "voiceId", voice.voiceId(), "speed", voice.speed(),
                        "emotion", line.emotion(), "durationSeconds", line.endSeconds() - line.startSeconds()),
                List.of(), tasks.size());
        tasks.put(task.getTaskKey(), task);
        return task;
    }

    private Map<String, Object> track(SoundTask task, SoundClip clip, double volume) {
        return Map.of("taskId", task.getId(), "type", task.getType(), "startSeconds", 0.0,
                "endSeconds", clip.durationSeconds(), "volume", volume, "telephone", false, "loop", true);
    }

    private SoundTask task(
            String projectId,
            String executionId,
            String key,
            String type,
            String text,
            Map<String, Object> parameters,
            List<String> dependencies,
            int order) {
        SoundTask task = new SoundTask();
        task.setId(IdUtil.fastSimpleUUID());
        task.setProjectId(projectId);
        task.setExecutionId(executionId);
        task.setTaskKey(key);
        task.setType(type);
        task.setText(text);
        task.setParametersJson(json.write(parameters));
        task.setDependenciesJson(json.write(dependencies));
        Map<String, Object> contentParameters = new LinkedHashMap<>(parameters);
        if ("DIALOGUE".equals(type) || "MUSIC".equals(type)) {
            contentParameters.remove("durationSeconds");
        }
        task.setFingerprint(DigestUtil.sha256Hex(type + "\n" + json.write(contentParameters)));
        task.setStatus("WAITING");
        task.setReused(false);
        task.setRetryable(false);
        task.setSortOrder(order);
        task.setCreatedAt(Instant.now());
        task.setUpdatedAt(task.getCreatedAt());
        if (List.of("DIALOGUE", "EFFECT", "MUSIC").contains(type)) {
            for (SoundTask old : mapper.reusable(projectId, task.getFingerprint())) {
                try {
                    storage.pathFor(old.getOutputPath());
                    task.setStatus("SUCCEEDED");
                    task.setOutputPath(old.getOutputPath());
                    task.setReused(true);
                    break;
                } catch (RuntimeException ignored) {
                    // 历史文件不可用时继续寻找下一条成功结果。
                }
            }
        }
        return task;
    }
}
