package com.ai168.vedio.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 可通过配置关闭的生产图片队列调度入口。 */
@Component
@ConditionalOnProperty(name = "vedio.image-tasks.scheduling-enabled", havingValue = "true", matchIfMissing = true)
public class ImageTaskScheduler implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger(ImageTaskScheduler.class);
    private final ImageTaskService taskService;
    private final AtomicBoolean busy = new AtomicBoolean();
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(
            1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(1), runnable -> {
                Thread thread = new Thread(runnable, "图片任务后台队列");
                thread.setDaemon(true);
                return thread;
            }, new ThreadPoolExecutor.AbortPolicy());

    public ImageTaskScheduler(ImageTaskService taskService) {
        this.taskService = taskService;
    }

    @Scheduled(
            initialDelayString = "${vedio.image-tasks.initial-delay-ms:5000}",
            fixedDelayString = "${vedio.image-tasks.poll-delay-ms:10000}")
    public void processPending() {
        if (worker.isShutdown() || !busy.compareAndSet(false, true)) {
            return;
        }
        try {
            worker.execute(() -> {
                try {
                    taskService.processPending();
                } finally {
                    busy.set(false);
                }
            });
        } catch (RejectedExecutionException exception) {
            busy.set(false);
            LOGGER.error("图片后台执行器已停止，任务仍保留在队列");
        }
    }

    @Override
    @PreDestroy
    public void close() {
        worker.shutdownNow();
    }
}
