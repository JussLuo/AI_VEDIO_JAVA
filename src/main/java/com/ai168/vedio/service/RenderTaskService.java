package com.ai168.vedio.service;

import com.ai168.vedio.dto.CreateRenderRequest;
import com.ai168.vedio.entity.RenderTask;
import java.util.List;
import java.util.Optional;

public interface RenderTaskService {
    RenderTask createRender(String scriptId, CreateRenderRequest request);

    /** 工作流只合成当前快照选择的分镜，保留旧接口的完整剧本覆盖规则。 */
    RenderTask createWorkflowRender(String scriptId, List<String> selectedShotIds, CreateRenderRequest request);

    Optional<RenderTask> findRenderById(String id);

    List<RenderTask> listScriptRenders(String scriptId);

    byte[] readRender(String id);
}
