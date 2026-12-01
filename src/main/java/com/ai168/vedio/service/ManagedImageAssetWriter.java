package com.ai168.vedio.service;

import cn.hutool.core.util.IdUtil;
import com.ai168.vedio.entity.Asset;
import com.ai168.vedio.entity.Shot;
import com.ai168.vedio.mapper.AssetMapper;
import com.ai168.vedio.mapper.ProjectMapper;
import com.ai168.vedio.mapper.ScriptMapper;
import com.ai168.vedio.mapper.ShotMapper;
import java.nio.file.Path;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

/** 统一处理新图片文件、素材元数据和事务失败时的文件补偿。 */
@Service
public class ManagedImageAssetWriter {
    private static final Logger LOGGER = LoggerFactory.getLogger(ManagedImageAssetWriter.class);
    private final AssetFileStorage fileStorage;
    private final AssetMapper assetMapper;
    private final ProjectMapper projectMapper;
    private final ShotMapper shotMapper;
    private final ScriptMapper scriptMapper;

    public ManagedImageAssetWriter(
            AssetFileStorage fileStorage,
            AssetMapper assetMapper,
            ProjectMapper projectMapper,
            ShotMapper shotMapper,
            ScriptMapper scriptMapper) {
        this.fileStorage = fileStorage;
        this.assetMapper = assetMapper;
        this.projectMapper = projectMapper;
        this.shotMapper = shotMapper;
        this.scriptMapper = scriptMapper;
    }

    @Transactional
    public Asset save(String projectId, String shotId, NewImage image) {
        validateTarget(projectId, shotId);
        AssetFileStorage.StoredFile file = image.sourceFile() == null
                ? fileStorage.saveImage(projectId, image.bytes(), image.mimeType())
                : fileStorage.saveImage(projectId, image.sourceFile(), image.mimeType());
        Instant now = Instant.now();
        Asset asset = new Asset(
                IdUtil.fastSimpleUUID(), projectId, shotId, image.assetType(), image.name(),
                file.relativePath(), file.mimeType(), file.size(), now, now);
        try {
            assetMapper.insert(asset);
            registerRollbackCleanup(asset);
            return asset;
        } catch (RuntimeException exception) {
            cleanFile(asset);
            throw exception;
        }
    }

    public void validateTarget(String projectId, String shotId) {
        if (projectMapper.selectById(projectId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "项目不存在");
        }
        if (shotId == null) {
            return;
        }
        Shot shot = shotMapper.selectById(shotId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "分镜不存在"));
        String ownerId = scriptMapper.selectById(shot.getScriptId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "剧本不存在"))
                .getProjectId();
        if (!projectId.equals(ownerId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "分镜不属于该项目");
        }
    }

    private void registerRollbackCleanup(Asset asset) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) {
                        cleanFile(asset);
                    }
                }
            });
        }
    }

    private void cleanFile(Asset asset) {
        try {
            fileStorage.delete(asset.getProjectId(), asset.getFilePath());
        } catch (RuntimeException exception) {
            LOGGER.error("新图片文件补偿清理失败，请检查托管目录");
        }
    }

    /** 本次新图片的受控内容和中文素材元数据。 */
    public record NewImage(
            Path sourceFile,
            byte[] bytes,
            String mimeType,
            String assetType,
            String name) {
    }
}
