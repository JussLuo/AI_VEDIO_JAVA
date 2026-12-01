package com.ai168.vedio.service;

import cn.hutool.core.util.IdUtil;
import com.ai168.vedio.entity.SoundQueueState;
import com.ai168.vedio.entity.SoundTask;
import com.ai168.vedio.entity.SoundTaskAttempt;
import com.ai168.vedio.mapper.SoundMapper;
import com.ai168.vedio.mapper.SoundQueueMapper;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.beans.BeanUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 跨声音批次限制远程生成名额，明确限额失败使用持久化有界退避。 */
@Service
public class SoundSubmissionQueue {
    private static final int MAX_DEFERRALS = 3;
    private final SoundQueueMapper queue;
    private final SoundMapper sounds;
    private final int maximum;
    private final TransactionTemplate transactions;

    public SoundSubmissionQueue(
            SoundQueueMapper queue,
            SoundMapper sounds,
            @Value("${vedio.sound-tasks.max-concurrent:1}") int maximum,
            PlatformTransactionManager transactionManager) {
        if (maximum < 1 || maximum > 100) {
            throw new IllegalArgumentException("声音供应商并发上限必须为1至100");
        }
        this.queue = queue;
        this.sounds = sounds;
        this.maximum = maximum;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /** 只有申请名额成功的未提交任务才允许调用供应商。 */
    @Transactional
    public boolean acquire(String taskId) {
        lock();
        Instant now = Instant.now();
        SoundQueueState state = queue.state(taskId).orElse(null);
        Instant cooldown = queue.cooldownUntil();
        if (cooldown != null && cooldown.isAfter(now)
                || state != null && (Boolean.TRUE.equals(state.getHoldsSlot())
                        || state.getNextAttemptAt() != null && state.getNextAttemptAt().isAfter(now))
                || queue.activeCount() >= maximum) {
            return false;
        }
        if (state == null) {
            state = new SoundQueueState();
            state.setTaskId(taskId);
            state.setHoldsSlot(true);
            state.setRetryCount(0);
            queue.insertState(state);
        } else {
            state.setHoldsSlot(true);
            queue.updateState(state);
        }
        return true;
    }

    /** 供应商已明确完成或失败时释放名额，未知提交不得调用。 */
    @Transactional
    public void release(String taskId) {
        lock();
        SoundQueueState state = queue.state(taskId).orElse(null);
        if (state == null) {
            // 标记遗留任务已结束远程生成，本地下载恢复不能继续占用供应商名额。
            state = new SoundQueueState();
            state.setTaskId(taskId);
            state.setHoldsSlot(false);
            state.setRetryCount(0);
            queue.insertState(state);
        } else {
            state.setHoldsSlot(false);
            queue.updateState(state);
        }
    }

    /** 升级前已经提交的任务也需记录名额，查询被拒绝后仍可安全待核对。 */
    @Transactional
    public void retainIfUntracked(String taskId) {
        lock();
        if (queue.state(taskId).isEmpty()) {
            SoundQueueState state = new SoundQueueState();
            state.setTaskId(taskId);
            state.setHoldsSlot(true);
            state.setRetryCount(0);
            queue.insertState(state);
        }
    }

    /** 明确限额失败归档旧尝试，冷却后重新排队；超过上限交由人工重试。 */
    public boolean defer(SoundTask task) {
        // 工作器在事务外执行；提交成功后才更新其快照，回滚不能漏写到finally。
        Deferral result = transactions.execute(status -> {
            SoundTask draft = new SoundTask();
            BeanUtils.copyProperties(task, draft);
            return deferInTransaction(draft);
        });
        if (result == null) {
            throw new IllegalStateException("声音排队状态保存失败");
        }
        BeanUtils.copyProperties(result.task(), task);
        return result.queued();
    }

    private Deferral deferInTransaction(SoundTask task) {
        lock();
        SoundQueueState state = queue.state(task.getId()).orElse(null);
        if (state == null) {
            state = new SoundQueueState();
            state.setTaskId(task.getId());
            state.setHoldsSlot(false);
            state.setRetryCount(0);
            queue.insertState(state);
        }
        int count = state.getRetryCount();
        state.setHoldsSlot(false);
        if (count >= MAX_DEFERRALS) {
            queue.updateState(state);
            task.setStatus("FAILED");
            task.setRetryable(true);
            task.setErrorMessage("供应商并发额度已满，已自动延后3次，请稍后手动重试");
            persistDeferral(task);
            return new Deferral(false, task);
        }
        Instant now = Instant.now();
        long delay = 30L << count;
        Instant next = now.plusSeconds(delay);
        SoundTaskAttempt attempt = new SoundTaskAttempt();
        attempt.setId(IdUtil.fastSimpleUUID());
        attempt.setTaskId(task.getId());
        attempt.setStatus("FAILED");
        attempt.setProviderTaskId(task.getProviderTaskId());
        attempt.setOutputPath(task.getOutputPath());
        attempt.setErrorMessage("供应商明确返回并发额度超限");
        attempt.setStartedAt(sounds.attempts(task.getId()).stream()
                .map(SoundTaskAttempt::getArchivedAt)
                .max(Instant::compareTo).orElse(task.getCreatedAt()));
        attempt.setFinishedAt(now);
        attempt.setArchivedAt(now);
        sounds.insertAttempt(attempt);
        state.setRetryCount(count + 1);
        state.setNextAttemptAt(next);
        queue.updateState(state);
        queue.extendCooldown(next);
        task.setStatus("WAITING");
        task.setProviderTaskId(null);
        task.setOutputPath(null);
        task.setRetryable(false);
        task.setErrorMessage("供应商并发额度已满，" + delay + "秒后自动排队重试（" + (count + 1) + "/3）");
        persistDeferral(task);
        return new Deferral(true, task);
    }

    private void persistDeferral(SoundTask task) {
        if (task.getClaimToken() == null) {
            return;
        }
        task.setUpdatedAt(Instant.now());
        if (sounds.finishTask(task) != 1) {
            throw new IllegalStateException("声音任务认领已变化，不能保存排队状态");
        }
        task.setClaimToken(null);
    }

    /** 仅在事务成功后交还工作器的状态快照。 */
    private record Deferral(boolean queued, SoundTask task) {
    }

    /** 已明确允许人工重试时清零单任务退避，不提前结束供应商全局冷却。 */
    @Transactional
    public void resetForManualRetry(String taskId) {
        lock();
        queue.state(taskId).ifPresent(state -> {
            state.setHoldsSlot(false);
            state.setRetryCount(0);
            state.setNextAttemptAt(null);
            queue.updateState(state);
        });
    }

    private void lock() {
        if (queue.lockGate() == null) {
            throw new IllegalStateException("声音并发队列尚未初始化");
        }
    }
}
