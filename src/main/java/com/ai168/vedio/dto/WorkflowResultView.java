package com.ai168.vedio.dto;

/** 节点已关联的结果，地址由后端资源接口生成。 */
public record WorkflowResultView(String type, String id, String url) {
}
