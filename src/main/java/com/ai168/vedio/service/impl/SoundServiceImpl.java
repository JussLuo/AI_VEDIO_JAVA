package com.ai168.vedio.service.impl;

import cn.hutool.core.util.IdUtil;
import com.ai168.vedio.dto.*;
import com.ai168.vedio.entity.ProjectVoices;
import com.ai168.vedio.entity.SoundExecution;
import com.ai168.vedio.entity.SoundTask;
import com.ai168.vedio.entity.SoundRetryRequest;
import com.ai168.vedio.entity.SoundTaskAttempt;
import com.ai168.vedio.entity.Workflow;
import com.ai168.vedio.entity.WorkflowSoundPlan;
import com.ai168.vedio.mapper.ProjectMapper;
import com.ai168.vedio.mapper.SoundMapper;
import com.ai168.vedio.mapper.SoundRetryMapper;
import com.ai168.vedio.mapper.WorkflowMapper;
import com.ai168.vedio.service.AudioFileStorage;
import com.ai168.vedio.service.SoundJson;
import com.ai168.vedio.service.SoundPlanExtractor;
import com.ai168.vedio.service.SoundPlanValidator;
import com.ai168.vedio.service.SoundService;
import com.ai168.vedio.service.SoundTaskPlanner;
import com.ai168.vedio.service.SoundSubmissionQueue;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** 声音工作台业务实现，声音保存不改变原工作流和视频任务。 */
@Service
public class SoundServiceImpl implements SoundService {
    private final SoundMapper mapper;
    private final SoundRetryMapper retries;
    private final WorkflowMapper workflows;
    private final ProjectMapper projects;
    private final SoundJson json;
    private final SoundPlanExtractor extractor;
    private final SoundPlanValidator validator;
    private final SoundTaskPlanner planner;
    private final AudioFileStorage storage;
    private final SoundSubmissionQueue submissionQueue;

    public SoundServiceImpl(
            SoundMapper mapper,
            SoundRetryMapper retries,
            WorkflowMapper workflows,
            ProjectMapper projects,
            SoundJson json,
            SoundPlanExtractor extractor,
            SoundPlanValidator validator,
            SoundTaskPlanner planner,
            AudioFileStorage storage,
            SoundSubmissionQueue submissionQueue) {
        this.mapper = mapper;
        this.retries = retries;
        this.workflows = workflows;
        this.projects = projects;
        this.json = json;
        this.extractor = extractor;
        this.validator = validator;
        this.planner = planner;
        this.storage = storage;
        this.submissionQueue = submissionQueue;
    }

    @Override
    public SoundPlan getPlan(String workflowId) {
        Workflow workflow = requireWorkflow(workflowId, false);
        WorkflowSoundPlan saved = mapper.plan(workflowId).orElse(null);
        if (saved == null) {
            return extractor.extract(workflow, getVoices(workflow.getProjectId()));
        }
        SoundPlan plan = json.read(saved.getPlanJson(), SoundPlan.class);
        if (workflow.getRevision().equals(plan.workflowRevision())) {
            return plan;
        }
        SoundPlan extracted = extractor.extract(workflow, plan.voices());
        List<String> issues = new ArrayList<>(extracted.issues());
        issues.add(0, "工作流已修改，已重新提取当前镜头，请核对并保存声音计划");
        return new SoundPlan(workflowId, workflow.getRevision(), plan.revision(), extracted.voices(),
                extracted.clips(), plan.musicPrompt(), plan.musicVolume(), issues);
    }

    @Override
    @Transactional
    public SoundPlan savePlan(String workflowId, SoundPlan plan) {
        Workflow workflow = requireWorkflow(workflowId, false);
        validator.validate(workflow, plan);
        workflow = requireWorkflow(workflowId, true);
        if (!workflow.getRevision().equals(plan.workflowRevision())) {
            throw error(HttpStatus.CONFLICT, "工作流已修改，请重新读取声音计划");
        }
        WorkflowSoundPlan old = mapper.plan(workflowId).orElse(null);
        if ((old == null ? 0L : old.getRevision()) != plan.revision()) {
            throw error(HttpStatus.CONFLICT, "声音计划版本冲突，请重新读取");
        }
        SoundPlan saved = new SoundPlan(workflowId, workflow.getRevision(), plan.revision() + 1,
                plan.voices(), plan.clips(), plan.musicPrompt(), plan.musicVolume(), List.of());
        WorkflowSoundPlan entity = new WorkflowSoundPlan();
        entity.setWorkflowId(workflowId);
        entity.setRevision(saved.revision());
        entity.setPlanJson(json.write(saved));
        entity.setUpdatedAt(Instant.now());
        if (old == null) {
            mapper.insertPlan(entity);
        } else if (mapper.updatePlan(entity, plan.revision()) != 1) {
            throw error(HttpStatus.CONFLICT, "声音计划版本冲突，请重新读取");
        }
        return saved;
    }

    @Override
    public List<SoundVoice> getVoices(String projectId) {
        requireProject(projectId);
        return mapper.voices(projectId).map(item -> List.of(json.read(item.getVoicesJson(), SoundVoice[].class)))
                .orElse(List.of());
    }

    @Override
    @Transactional
    public List<SoundVoice> saveVoices(String projectId, List<SoundVoice> voices) {
        requireProject(projectId);
        validator.validateVoices(voices);
        ProjectVoices entity = new ProjectVoices();
        entity.setProjectId(projectId);
        entity.setVoicesJson(json.write(voices));
        entity.setUpdatedAt(Instant.now());
        if (mapper.updateVoices(entity) == 0) {
            mapper.insertVoices(entity);
        }
        return List.copyOf(voices);
    }

    @Override
    public SoundPreview preview(String workflowId, CreateSoundExecutionRequest request) {
        Workflow workflow = requireWorkflow(workflowId, false);
        SoundPlan plan = getPlan(workflowId);
        validateRequest(request);
        List<String> reasons = new ArrayList<>();
        List<SoundTask> tasks = List.of();
        try {
            validateSelection(workflow, plan, request);
            tasks = planner.plan(workflow.getProjectId(), IdUtil.fastSimpleUUID(), plan, request.videoNodeKeys());
        } catch (ResponseStatusException exception) {
            reasons.add(exception.getReason());
        }
        return new SoundPreview(workflowId, plan.revision(), request.videoNodeKeys().size(),
                count(tasks, "DIALOGUE"), count(tasks, "EFFECT"), count(tasks, "MUSIC"),
                (int) tasks.stream().filter(task -> Boolean.TRUE.equals(task.getReused())).count(), reasons);
    }

    @Override
    @Transactional
    public SoundExecutionView create(String workflowId, CreateSoundExecutionRequest request) {
        Workflow workflow = requireWorkflow(workflowId, false);
        validateRequest(request);
        if (request.requestId() == null || request.requestId().isBlank() || request.requestId().length() > 80) {
            throw error(HttpStatus.BAD_REQUEST, "创建批次必须提供最多80字的幂等请求标识");
        }
        SoundExecution existing = mapper.request(workflowId, request.requestId()).orElse(null);
        if (existing != null) {
            if (!json.write(request).equals(existing.getRequestJson())) {
                throw error(HttpStatus.CONFLICT, "同一幂等请求标识不能用于不同参数");
            }
            return view(existing);
        }
        SoundPlan plan = getPlan(workflowId);
        validateSelection(workflow, plan, request);
        workflow = requireWorkflow(workflowId, true);
        existing = mapper.request(workflowId, request.requestId()).orElse(null);
        if (existing != null) {
            if (!json.write(request).equals(existing.getRequestJson())) {
                throw error(HttpStatus.CONFLICT, "同一幂等请求标识不能用于不同参数");
            }
            return view(existing);
        }
        Long currentPlanRevision = mapper.plan(workflowId).map(WorkflowSoundPlan::getRevision).orElse(0L);
        if (!workflow.getRevision().equals(plan.workflowRevision()) || !currentPlanRevision.equals(plan.revision())) {
            throw error(HttpStatus.CONFLICT, "工作流或声音计划在预览后已修改，请重新读取");
        }
        SoundExecution execution = new SoundExecution();
        execution.setId(IdUtil.fastSimpleUUID());
        execution.setWorkflowId(workflowId);
        execution.setProjectId(workflow.getProjectId());
        execution.setRequestId(request.requestId());
        execution.setRequestJson(json.write(request));
        execution.setPlanJson(json.write(plan));
        execution.setStatus("RUNNING");
        execution.setCreatedAt(Instant.now());
        execution.setUpdatedAt(execution.getCreatedAt());
        mapper.insertExecution(execution);
        planner.plan(workflow.getProjectId(), execution.getId(), plan, request.videoNodeKeys())
                .forEach(mapper::insertTask);
        return view(execution);
    }

    @Override
    public List<SoundExecutionView> list(String workflowId) {
        requireWorkflow(workflowId, false);
        return mapper.executions(workflowId).stream().map(this::view).toList();
    }

    @Override
    public SoundExecutionView getExecution(String id) {
        return view(requireExecution(id));
    }

    @Override
    @Transactional
    public SoundExecutionView retry(String executionId, String taskId) {
        retries.executionForUpdate(executionId)
                .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "声音批次不存在"));
        SoundTask task = mapper.taskForUpdate(taskId)
                .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "声音任务不存在"));
        if (!executionId.equals(task.getExecutionId())) {
            throw error(HttpStatus.NOT_FOUND, "声音任务不属于此批次");
        }
        Instant now = Instant.now();
        if (!retryFailedTask(task, now)) {
            throw error(HttpStatus.CONFLICT, "只有明确可重发的失败任务允许重试，待核对任务禁止重复收费");
        }
        mapper.refreshExecutionStatus(executionId, now);
        return view(requireExecution(executionId));
    }

    @Override
    @Transactional
    public SoundExecutionView retryAll(String executionId, CreateSoundRetryRequest request) {
        if (request == null || request.requestId() == null
                || !request.requestId().matches("[A-Za-z0-9_-]{1,80}")) {
            throw error(HttpStatus.BAD_REQUEST, "一键重试必须提供有效的幂等请求标识");
        }
        SoundExecution execution = retries.executionForUpdate(executionId)
                .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "声音批次不存在"));
        if (retries.exists(executionId, request.requestId())) {
            return view(execution);
        }
        List<SoundTask> tasks = mapper.tasks(executionId);
        if (tasks.stream().anyMatch(task -> "NEEDS_REVIEW".equals(task.getStatus()))) {
            throw error(HttpStatus.CONFLICT, "批次含待核对任务，请先核对原任务和账单，不能一键重发");
        }
        Instant now = Instant.now();
        List<String> queued = new ArrayList<>();
        for (SoundTask candidate : tasks.stream()
                .filter(task -> "FAILED".equals(task.getStatus()) && Boolean.TRUE.equals(task.getRetryable()))
                .sorted(Comparator.comparing(SoundTask::getId)).toList()) {
            SoundTask current = mapper.taskForUpdate(candidate.getId()).orElseThrow();
            if (retryFailedTask(current, now)) {
                queued.add(current.getId());
            }
        }
        SoundRetryRequest record = new SoundRetryRequest();
        record.setExecutionId(executionId);
        record.setRequestId(request.requestId());
        record.setTaskIdsJson(json.write(queued));
        record.setCreatedAt(now);
        retries.insert(record);
        mapper.refreshExecutionStatus(executionId, now);
        return view(requireExecution(executionId));
    }

    private boolean retryFailedTask(SoundTask task, Instant now) {
        if (mapper.retryTask(task.getId(), now) != 1) {
            return false;
        }
        SoundTaskAttempt attempt = new SoundTaskAttempt();
        attempt.setId(IdUtil.fastSimpleUUID());
        attempt.setTaskId(task.getId());
        attempt.setStatus(task.getStatus());
        attempt.setProviderTaskId(task.getProviderTaskId());
        attempt.setOutputPath(task.getOutputPath());
        attempt.setErrorMessage(task.getErrorMessage());
        attempt.setStartedAt(mapper.attempts(task.getId()).stream()
                .map(SoundTaskAttempt::getArchivedAt)
                .max(Instant::compareTo).orElse(task.getCreatedAt()));
        attempt.setFinishedAt(task.getUpdatedAt());
        attempt.setArchivedAt(now);
        mapper.insertAttempt(attempt);
        submissionQueue.resetForManualRetry(task.getId());
        return true;
    }

    @Override
    public Path taskContent(String id) {
        SoundTask task = requireTask(id);
        if (!"SUCCEEDED".equals(task.getStatus())) {
            throw error(HttpStatus.CONFLICT, "声音任务尚未成功");
        }
        return existingContent(task.getOutputPath());
    }

    @Override
    public Path executionContent(String id) {
        SoundExecution execution = requireExecution(id);
        if (!"SUCCEEDED".equals(execution.getStatus())) {
            throw error(HttpStatus.CONFLICT, "声音批次尚未成功");
        }
        return existingContent(execution.getOutputPath());
    }

    private Path existingContent(String filename) {
        try {
            return storage.pathFor(filename);
        } catch (com.ai168.vedio.service.SoundApiException exception) {
            throw error(HttpStatus.NOT_FOUND, "声音结果文件不存在或路径无效");
        }
    }

    private void validateRequest(CreateSoundExecutionRequest request) {
        if (request == null || request.expectedRevision() == null || request.expectedRevision() < 0
                || request.videoNodeKeys() == null || request.videoNodeKeys().isEmpty()
                || request.videoNodeKeys().size() > 100 || request.videoNodeKeys().stream().anyMatch(Objects::isNull)
                || new HashSet<>(request.videoNodeKeys()).size() != request.videoNodeKeys().size()) {
            throw error(HttpStatus.BAD_REQUEST, "请选择1至100个不同视频节点并提供有效声音版本");
        }
    }

    private void validateSelection(Workflow workflow, SoundPlan plan, CreateSoundExecutionRequest request) {
        if (!plan.revision().equals(request.expectedRevision())) {
            throw error(HttpStatus.CONFLICT, "声音计划版本已过期");
        }
        validator.validateSelected(workflow, plan, request.videoNodeKeys());
        mapper.plan(workflow.getId()).ifPresent(saved -> {
            SoundPlan persisted = json.read(saved.getPlanJson(), SoundPlan.class);
            if (!workflow.getRevision().equals(persisted.workflowRevision())) {
                throw error(HttpStatus.CONFLICT, "工作流已修改，请核对并保存重新提取的声音计划");
            }
        });
        List<String> keys = plan.clips().stream().map(SoundClip::videoNodeKey).toList();
        if (!keys.containsAll(request.videoNodeKeys())) {
            throw error(HttpStatus.BAD_REQUEST, "所选视频节点不属于当前声音计划");
        }
    }

    private int count(List<SoundTask> tasks, String type) {
        return (int) tasks.stream().filter(task -> type.equals(task.getType())).count();
    }

    private Workflow requireWorkflow(String id, boolean lock) {
        return (lock ? workflows.selectByIdForUpdate(id) : workflows.selectById(id))
                .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "工作流不存在"));
    }

    private void requireProject(String id) {
        if (projects.selectById(id).isEmpty()) {
            throw error(HttpStatus.NOT_FOUND, "项目不存在");
        }
    }

    private SoundExecution requireExecution(String id) {
        return mapper.execution(id).orElseThrow(() -> error(HttpStatus.NOT_FOUND, "声音批次不存在"));
    }

    private SoundTask requireTask(String id) {
        return mapper.task(id).orElseThrow(() -> error(HttpStatus.NOT_FOUND, "声音任务不存在"));
    }

    private SoundExecutionView view(SoundExecution execution) {
        List<SoundTaskView> tasks = mapper.tasks(execution.getId()).stream().map(task -> new SoundTaskView(
                task.getId(), task.getTaskKey(), task.getType(),
                "WAITING".equals(task.getStatus()) ? "QUEUED" : task.getStatus(), task.getText(),
                task.getOutputPath() == null ? null : "/api/sound-tasks/" + task.getId() + "/content",
                task.getErrorMessage(), task.getReused(), Boolean.TRUE.equals(task.getRetryable()))).toList();
        return new SoundExecutionView(execution.getId(), execution.getWorkflowId(), execution.getStatus(),
                execution.getCreatedAt(), tasks, execution.getOutputPath() == null ? null
                        : "/api/sound-executions/" + execution.getId() + "/content", execution.getErrorMessage());
    }

    private ResponseStatusException error(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}
