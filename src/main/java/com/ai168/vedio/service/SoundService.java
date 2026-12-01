package com.ai168.vedio.service;

import com.ai168.vedio.dto.*;
import java.nio.file.Path;
import java.util.List;

/** 声音独立计划、预览与批次服务。 */
public interface SoundService {
    SoundPlan getPlan(String workflowId);

    SoundPlan savePlan(String workflowId, SoundPlan plan);

    List<SoundVoice> getVoices(String projectId);

    List<SoundVoice> saveVoices(String projectId, List<SoundVoice> voices);

    SoundPreview preview(String workflowId, CreateSoundExecutionRequest request);

    SoundExecutionView create(String workflowId, CreateSoundExecutionRequest request);

    List<SoundExecutionView> list(String workflowId);

    SoundExecutionView getExecution(String id);

    SoundExecutionView retry(String executionId, String taskId);

    SoundExecutionView retryAll(String executionId, CreateSoundRetryRequest request);

    Path taskContent(String id);

    Path executionContent(String id);
}
