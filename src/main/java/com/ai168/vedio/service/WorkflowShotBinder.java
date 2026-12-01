package com.ai168.vedio.service;

import com.ai168.vedio.dto.CreateScriptRequest;
import com.ai168.vedio.dto.WorkflowShotInput;
import com.ai168.vedio.dto.WorkflowView;
import com.ai168.vedio.entity.Shot;
import com.ai168.vedio.entity.WorkflowExecution;
import com.ai168.vedio.mapper.ShotMapper;
import com.ai168.vedio.mapper.WorkflowExecutionMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** 执行时绑定稳定剧本与同编号物理分镜，历史分镜和历史任务输入始终保留。 */
@Component
public class WorkflowShotBinder {
    private final WorkflowExecutionMapper executions;
    private final ScriptService scripts;
    private final ShotMapper shots;
    private final ObjectMapper json;

    public WorkflowShotBinder(
            WorkflowExecutionMapper executions,
            ScriptService scripts,
            ShotMapper shots,
            ObjectMapper json) {
        this.executions = executions;
        this.scripts = scripts;
        this.shots = shots;
        this.json = json;
    }

    public String bindScript(WorkflowExecution execution) {
        String existing = executions.selectScriptId(execution.getWorkflowId()).orElse(null);
        if (existing != null) {
            return existing;
        }
        WorkflowView graph = graph(execution);
        String scriptId = scripts.createScript(execution.getProjectId(), new CreateScriptRequest(
                graph.name(), "工作流「" + graph.name() + "」中已确认执行的分镜。")).getId();
        executions.insertScriptBinding(execution.getWorkflowId(), scriptId, Instant.now());
        return scriptId;
    }

    public Shot bindShot(WorkflowExecution execution, WorkflowShotInput input) {
        if (input == null) {
            throw new IllegalStateException("执行快照缺少关联分镜");
        }
        String scriptId = bindScript(execution);
        Shot shot = shots.selectByScriptId(scriptId).stream()
                .filter(existing -> input.shotNumber().equals(existing.getShotNumber()))
                .findFirst().orElse(null);
        boolean created = shot == null;
        if (created) {
            shot = new Shot();
            shot.setId(UUID.randomUUID().toString());
            shot.setScriptId(scriptId);
            shot.setShotNumber(input.shotNumber());
            shot.setCreatedAt(Instant.now());
        }
        shot.setVisualDescription(input.visualDescription());
        shot.setVideoPrompt(input.videoPrompt());
        shot.setDurationSeconds(input.durationSeconds());
        shot.setUpdatedAt(Instant.now());
        if (created) {
            shots.insert(shot);
        } else {
            shots.update(shot);
        }
        return shot;
    }

    public WorkflowView graph(WorkflowExecution execution) {
        try {
            return json.readValue(execution.getGraphSnapshotJson(), WorkflowView.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("工作流执行图快照损坏", exception);
        }
    }
}
