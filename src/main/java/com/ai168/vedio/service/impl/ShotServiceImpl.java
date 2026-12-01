package com.ai168.vedio.service.impl;

import cn.hutool.core.util.IdUtil;
import com.ai168.vedio.dto.SaveShotRequest;
import com.ai168.vedio.entity.Shot;
import com.ai168.vedio.mapper.ScriptMapper;
import com.ai168.vedio.mapper.ShotMapper;
import com.ai168.vedio.service.ShotService;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ShotServiceImpl implements ShotService {
    private final ShotMapper shotMapper;
    private final ScriptMapper scriptMapper;

    public ShotServiceImpl(ShotMapper shotMapper, ScriptMapper scriptMapper) {
        this.shotMapper = shotMapper;
        this.scriptMapper = scriptMapper;
    }

    @Override
    public Shot createShot(String scriptId, SaveShotRequest request) {
        requireScript(scriptId);
        ensureNumberAvailable(scriptId, request.shotNumber(), null);
        Instant now = Instant.now();
        Shot shot = new Shot(
                IdUtil.fastSimpleUUID(),
                scriptId,
                request.shotNumber(),
                request.visualDescription().trim(),
                request.videoPrompt().trim(),
                request.durationSeconds(),
                now,
                now);
        try {
            shotMapper.insert(shot);
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "镜头序号已存在", exception);
        }
        return shot;
    }

    @Override
    @Transactional
    public List<Shot> createShots(String scriptId, List<SaveShotRequest> requests) {
        requireScript(scriptId);
        if (requests == null || requests.isEmpty() || requests.size() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "一次须导入 1 到 100 个分镜");
        }
        Set<Integer> numbers = new HashSet<>();
        for (SaveShotRequest request : requests) {
            if (request == null || request.shotNumber() == null
                    || request.shotNumber() < 1 || request.durationSeconds() == null
                    || request.durationSeconds() < 1 || request.durationSeconds() > 60
                    || request.visualDescription() == null || request.visualDescription().isBlank()
                    || request.videoPrompt() == null || request.videoPrompt().isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "分镜字段无效");
            }
            if (!numbers.add(request.shotNumber())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "导入内容中镜头序号重复");
            }
            ensureNumberAvailable(scriptId, request.shotNumber(), null);
        }
        return requests.stream().map(request -> createShot(scriptId, request)).toList();
    }

    @Override
    public List<Shot> listScriptShots(String scriptId) {
        requireScript(scriptId);
        return shotMapper.selectByScriptId(scriptId);
    }

    @Override
    public Optional<Shot> findShotById(String id) {
        return shotMapper.selectById(id);
    }

    @Override
    public Optional<Shot> updateShot(String id, SaveShotRequest request) {
        Optional<Shot> existing = shotMapper.selectById(id);
        if (existing.isEmpty()) {
            return Optional.empty();
        }
        Shot shot = existing.get();
        ensureNumberAvailable(shot.getScriptId(), request.shotNumber(), id);
        shot.setShotNumber(request.shotNumber());
        shot.setVisualDescription(request.visualDescription().trim());
        shot.setVideoPrompt(request.videoPrompt().trim());
        shot.setDurationSeconds(request.durationSeconds());
        shot.setUpdatedAt(Instant.now());
        try {
            shotMapper.update(shot);
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "镜头序号已存在", exception);
        }
        return Optional.of(shot);
    }

    @Override
    public boolean deleteShot(String id) {
        return shotMapper.deleteById(id) > 0;
    }

    private void requireScript(String scriptId) {
        if (scriptMapper.selectById(scriptId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "剧本不存在");
        }
    }

    private void ensureNumberAvailable(String scriptId, Integer shotNumber, String excludedId) {
        if (shotMapper.countByScriptAndNumber(scriptId, shotNumber, excludedId) > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "镜头序号已存在");
        }
    }
}
