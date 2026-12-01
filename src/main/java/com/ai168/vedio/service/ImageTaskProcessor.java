package com.ai168.vedio.service;

import com.ai168.vedio.entity.Asset;
import com.ai168.vedio.entity.ImageTask;
import com.ai168.vedio.mapper.ImageTaskMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** 图片任务后台处理器，持久化认领后才允许一次付费提交。 */
@Service
public class ImageTaskProcessor {
    private static final Logger LOGGER = LoggerFactory.getLogger(ImageTaskProcessor.class);
    private final ImageTaskMapper taskMapper;
    private final ImageGenerationClient client;
    private final ImageReferencePreparer referencePreparer;
    private final GeneratedImageStorage storage;
    private final ObjectMapper objectMapper;
    private final Environment environment;
    private final TransactionTemplate transactionTemplate;
    private final ConcurrentMap<String, Object> activeSubmissions = new ConcurrentHashMap<>();

    public ImageTaskProcessor(
            ImageTaskMapper taskMapper,
            ImageGenerationClient client,
            ImageReferencePreparer referencePreparer,
            GeneratedImageStorage storage,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager,
            Environment environment) {
        this.taskMapper = taskMapper;
        this.client = client;
        this.referencePreparer = referencePreparer;
        this.storage = storage;
        this.objectMapper = objectMapper;
        this.environment = environment;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /** 暂停调用方事务，保证认领和预测标识在网络请求前后独立持久化。 */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void processPending() {
        if (Thread.currentThread().isInterrupted()) {
            return;
        }
        for (ImageTask task : taskMapper.selectPending()) {
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            try {
                if ("QUEUED".equals(task.getStatus())) {
                    submit(task);
                } else if ("PROCESSING".equals(task.getStatus())) {
                    poll(task);
                }
            } catch (RuntimeException exception) {
                LOGGER.error("图片任务后台处理暂时失败，请核对持久化状态");
            }
        }
    }

    private void submit(ImageTask task) {
        Object claim = new Object();
        if (activeSubmissions.putIfAbsent(task.getId(), claim) != null) {
            return;
        }
        try {
            claimAndSubmit(task);
        } finally {
            activeSubmissions.remove(task.getId(), claim);
        }
    }

    /** 只表示当前进程仍在处理的提交，进程重启不会把中断任务当作活动请求。 */
    public boolean isSubmitting(String id) {
        return id != null && activeSubmissions.containsKey(id);
    }

    private void claimAndSubmit(ImageTask task) {
        if (Thread.currentThread().isInterrupted()) {
            return;
        }
        task.setErrorMessage(ImageProviders.isDirect(task.getProvider())
                ? ImageProviders.label(task.getProvider()) + " 图片正在生成，长请求由后台处理"
                : "图片任务正在提交；若进程中断，请人工核对 Replicate 任务");
        task.setUpdatedAt(Instant.now());
        if (taskMapper.claimQueued(task) != 1) {
            return;
        }
        task.setStatus("SUBMITTING");
        List<ReplicateImageClient.ImageData> images;
        try {
            if (!client.isConfigured(task.getProvider())) {
                fail(task, "SUBMITTING", "图片提供商未配置或配置无效");
                return;
            }
            images = prepareInputs(task);
        } catch (ReferenceSizeExceededException exception) {
            fail(task, "SUBMITTING", exception.getMessage());
            return;
        } catch (RuntimeException exception) {
            fail(task, "SUBMITTING", "图片参考素材准备失败，请检查项目托管素材");
            return;
        }
        try {
            ImageGenerationClient.Submission submission = client.submit(task, images);
            if (submission.imageBytes() != null) {
                storeSubmittedResult(task, submission.imageBytes());
                return;
            }
            String predictionId = submission.predictionId();
            if (predictionId == null || !predictionId.matches("[A-Za-z0-9]{1,100}")) {
                throw new ImageSubmissionUncertainException("图片任务提交结果不明确");
            }
            task.setPredictionId(predictionId);
            task.setStatus("PROCESSING");
            task.setErrorMessage(null);
            task.setUpdatedAt(Instant.now());
            taskMapper.updateState(task, "SUBMITTING");
        } catch (ImageSubmissionRejectedException exception) {
            fail(task, "SUBMITTING", submissionMessage(exception,
                    "图片提供商明确拒绝任务，请检查密钥、权限、额度和输入"));
        } catch (ImageSubmissionUncertainException exception) {
            task.setStatus("SUBMITTING");
            task.setErrorMessage(submissionMessage(exception,
                    "图片任务提交结果不明确，请人工核对原任务，系统不会自动再次提交"));
            updateSafely(task, "SUBMITTING");
        } catch (RuntimeException exception) {
            task.setStatus("SUBMITTING");
            task.setErrorMessage("图片任务提交结果不明确，请人工核对原任务，系统不会自动再次提交");
            updateSafely(task, "SUBMITTING");
        }
    }

    private String submissionMessage(RuntimeException exception, String fallback) {
        String message = TaskErrorMessages.sanitize(exception.getMessage(), environment);
        return message == null || message.isBlank() ? fallback : message;
    }

    private List<ReplicateImageClient.ImageData> prepareInputs(ImageTask task) {
        try {
            List<String> ids = objectMapper.readValue(task.getReferenceAssetIdsJson(), new TypeReference<>() {
            });
            List<ReplicateImageClient.ImageData> images = new ArrayList<>();
            long total = 0;
            for (String id : ids) {
                ReplicateImageClient.ImageData image = referencePreparer.loadForModel(task.getProjectId(), id);
                total += image.byteSize();
                if (ImageProviders.isDirect(task.getProvider()) && total > OpenAiImageClient.MAX_REFERENCE_TOTAL_BYTES) {
                    throw new ReferenceSizeExceededException();
                }
                images.add(image);
            }
            return List.copyOf(images);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("图片参考素材快照无效");
        }
    }

    private void poll(ImageTask task) {
        ReplicateImageClient.Prediction prediction;
        try {
            prediction = client.getPrediction(task);
        } catch (RuntimeException exception) {
            task.setErrorMessage("查询图片生成进度暂时失败，系统稍后仅重试查询");
            updateSafely(task, "PROCESSING");
            return;
        }
        String status = prediction == null ? null : prediction.status();
        if (status == null) {
            fail(task, "PROCESSING", "上游返回未知图片任务状态");
            return;
        }
        switch (status) {
            case "starting", "processing" -> {
                if (task.getErrorMessage() != null) {
                    task.setErrorMessage(null);
                    updateSafely(task, "PROCESSING");
                }
            }
            case "failed", "canceled" -> fail(task, "PROCESSING", "图片生成失败或已取消");
            case "succeeded" -> storeResult(task, prediction.outputUrl());
            default -> fail(task, "PROCESSING", "上游返回未知图片任务状态");
        }
    }

    private void storeResult(ImageTask task, String outputUrl) {
        if (outputUrl == null || outputUrl.isBlank()) {
            fail(task, "PROCESSING", "图片生成结果缺少有效交付地址");
            return;
        }
        try {
            transactionTemplate.executeWithoutResult(transaction -> {
                ImageTask current = taskMapper.selectById(task.getId()).orElse(null);
                if (current == null || !"PROCESSING".equals(current.getStatus())) {
                    return;
                }
                Asset asset = storage.save(task.getProjectId(), task.getShotId(), outputUrl);
                ImageTask completion = new ImageTask();
                completion.setId(task.getId());
                completion.setOutputAssetId(asset.getId());
                completion.setUpdatedAt(Instant.now());
                if (taskMapper.complete(completion) != 1) {
                    throw new CompletionClaimLostException();
                }
            });
        } catch (CompletionClaimLostException exception) {
            // 另一执行器已保存终态，本次事务回滚并补偿自己的新文件。
        } catch (RuntimeException exception) {
            fail(task, "PROCESSING", "生成图片下载或托管失败，请检查项目素材");
        }
    }

    private void storeSubmittedResult(ImageTask task, byte[] bytes) {
        try {
            transactionTemplate.executeWithoutResult(transaction -> {
                ImageTask current = taskMapper.selectById(task.getId()).orElse(null);
                if (current == null || !"SUBMITTING".equals(current.getStatus())) {
                    return;
                }
                Asset asset = storage.saveBytes(task.getProjectId(), task.getShotId(), bytes);
                ImageTask completion = new ImageTask();
                completion.setId(task.getId());
                completion.setOutputAssetId(asset.getId());
                completion.setUpdatedAt(Instant.now());
                if (taskMapper.completeSubmitted(completion) != 1) {
                    throw new CompletionClaimLostException();
                }
            });
        } catch (CompletionClaimLostException exception) {
            // 终态认领已失效，事务回滚并补偿本次新文件。
        } catch (RuntimeException exception) {
            fail(task, "SUBMITTING", "生成图片托管失败，请核对原任务与项目素材");
        }
    }

    private void fail(ImageTask task, String expectedStatus, String message) {
        task.setStatus("FAILED");
        task.setOutputAssetId(null);
        task.setErrorMessage(message);
        updateSafely(task, expectedStatus);
    }

    private void updateSafely(ImageTask task, String expectedStatus) {
        task.setUpdatedAt(Instant.now());
        try {
            taskMapper.updateState(task, expectedStatus);
        } catch (RuntimeException exception) {
            LOGGER.error("图片任务状态暂时无法保存，请核对上游任务");
        }
    }

    private static final class CompletionClaimLostException extends RuntimeException {
    }

    private static final class ReferenceSizeExceededException extends RuntimeException {
        ReferenceSizeExceededException() {
            super("OpenAI 参考素材总大小超过 50 MiB，请减少参考图数量或尺寸");
        }
    }
}
