# 本地工作台前端

此目录是独立的 React/Vite 前端，仅通过 HTTP `/api` 调用 Spring Boot 后端。

## 启动

1. 先按后端配置启动 Spring Boot（默认 `127.0.0.1:8080`）。数据库、文本模型、Replicate 密钥和 FFmpeg 路径均由后端本机配置管理。
2. 在此目录运行 `npm ci`，再运行 `npm run dev`。
3. 打开终端显示的本地网址，创建项目和剧本。

Vite 开发服务器默认将 `/api` 转发到 `http://127.0.0.1:8080`。修改后端端口时，在启动前设置 `VEDIO_API_TARGET` 环境变量。前端不存储 AI 密钥。节点工作流、模型配置及 Codex 导入说明见[项目 README](../README.md)。

## 验证

运行 `npm test` 和 `npm run build`。
