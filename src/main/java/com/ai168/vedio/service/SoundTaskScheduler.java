package com.ai168.vedio.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 后台声音轮询开关允许本机测试禁止供应商调用。 */
@Component
@ConditionalOnProperty(name = "vedio.sound-tasks.scheduling-enabled", havingValue = "true", matchIfMissing = true)
public class SoundTaskScheduler {
    private final SoundTaskWorker worker;

    public SoundTaskScheduler(SoundTaskWorker worker) {
        this.worker = worker;
    }

    @Scheduled(fixedDelayString = "${vedio.sound-tasks.poll-delay-ms:3000}")
    public void poll() {
        worker.processPending();
    }
}
