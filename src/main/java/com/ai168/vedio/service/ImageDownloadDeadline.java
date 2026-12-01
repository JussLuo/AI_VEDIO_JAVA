package com.ai168.vedio.service;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 覆盖整个下载的截止监控，关闭真实响应流以解除阻塞读取。 */
final class ImageDownloadDeadline implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger(ImageDownloadDeadline.class);
    private final long deadlineNanos;
    private final AtomicBoolean expired = new AtomicBoolean();
    private final AtomicReference<InputStream> body = new AtomicReference<>();
    private final ScheduledThreadPoolExecutor executor;
    private final ScheduledFuture<?> expiration;

    ImageDownloadDeadline(Duration timeout) {
        deadlineNanos = System.nanoTime() + timeout.toNanos();
        executor = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "生成图片下载截止");
            thread.setDaemon(true);
            return thread;
        });
        executor.setRemoveOnCancelPolicy(true);
        executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        expiration = executor.schedule(this::expire, timeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    void attach(InputStream input) {
        body.set(input);
        check();
    }

    void check() {
        if (expired.get() || System.nanoTime() - deadlineNanos >= 0) {
            expire();
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "生成图片下载超时，正文读取已取消");
        }
    }

    private void expire() {
        expired.set(true);
        closeBody();
    }

    private void closeBody() {
        InputStream input = body.getAndSet(null);
        if (input != null) {
            try {
                input.close();
            } catch (IOException exception) {
                LOGGER.error("关闭生成图片下载响应失败");
            }
        }
    }

    @Override
    public void close() {
        expiration.cancel(false);
        executor.shutdownNow();
        closeBody();
        try {
            if (!executor.awaitTermination(1, TimeUnit.SECONDS)) {
                LOGGER.error("生成图片下载截止监控未及时停止");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }
}
