package com.ai168.vedio.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 可关闭的工作流调度，仅推进数据库状态和下层队列引用。 */
@Component
@ConditionalOnProperty(
        prefix = "vedio.workflow-executions",
        name = "scheduling-enabled",
        havingValue = "true",
        matchIfMissing = true)
public class WorkflowExecutionScheduler {
    private final WorkflowExecutionService executions;

    public WorkflowExecutionScheduler(WorkflowExecutionService executions) {
        this.executions = executions;
    }

    @Scheduled(
            initialDelayString = "${vedio.workflow-executions.initial-delay-ms:1500}",
            fixedDelayString = "${vedio.workflow-executions.poll-interval-ms:2000}")
    public void processPending() {
        executions.processPending();
    }
}
