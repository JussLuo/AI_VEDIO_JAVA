package com.ai168.vedio.service;

import com.ai168.vedio.entity.VideoTask;
import com.ai168.vedio.service.ReplicateVideoClient.ImageData;
import com.ai168.vedio.service.ReplicateVideoClient.Prediction;
import java.util.Map;
import org.springframework.stereotype.Component;

/** 按任务已保存的模型分流，避免RunningHub任务被发给Replicate。 */
@Component
public class VideoGenerationGateway {
    private final ReplicateVideoClient replicate;
    private final RunningHubVideoClient runningHub;
    private final VideoModelCatalog models;

    public VideoGenerationGateway(ReplicateVideoClient replicate, RunningHubVideoClient runningHub, VideoModelCatalog models) {
        this.replicate = replicate;
        this.runningHub = runningHub;
        this.models = models;
    }

    public String submit(VideoTask task, Map<String, ImageData> images) {
        return runningHub(task) ? runningHub.submit(task, images) : replicate.submit(task, images);
    }

    public Prediction query(VideoTask task) {
        return runningHub(task) ? runningHub.getPrediction(task.getPredictionId())
                : replicate.getPrediction(task.getPredictionId());
    }

    private boolean runningHub(VideoTask task) {
        String model = task.getModel() == null ? "seedance-2.0" : task.getModel();
        return "runninghub".equals(models.definition(model).provider());
    }
}
