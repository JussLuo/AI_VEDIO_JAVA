/** 工作流格式与节点类型；标识值保持与后端一致。 */
import { VIDEO_RESOLUTIONS, VIDEO_ASPECT_RATIOS, type VideoModel } from '../video-models'
export {
  VIDEO_MODELS, VIDEO_RESOLUTIONS, VIDEO_ASPECT_RATIOS, videoParameterOptions, type VideoModel,
} from '../video-models'

export const NODE_TYPES = [
  'BRIEF', 'CHARACTER', 'STORY', 'BACKGROUND', 'ART_STYLE', 'SHOT', 'IMAGE', 'VIDEO', 'RENDER',
] as const

export type NodeType = typeof NODE_TYPES[number]
export type WorkflowResultType = 'IMAGE' | 'VIDEO' | 'RENDER'
export type SourcePort = 'context' | 'image' | 'video'
export type TargetPort = 'context' | 'referenceImage' | 'firstFrame' | 'lastFrame' | 'video'

export const EXECUTION_STATUSES = ['QUEUED', 'RUNNING', 'NEEDS_REVIEW', 'SUCCEEDED', 'FAILED'] as const
export type ExecutionStatus = typeof EXECUTION_STATUSES[number]
export const NODE_EXECUTION_STATUSES = [
  ...EXECUTION_STATUSES, 'WAITING', 'DISPATCHING', 'REUSED', 'BLOCKED',
] as const
export type NodeExecutionStatus = typeof NODE_EXECUTION_STATUSES[number]
export const NODE_STATUSES = ['DRAFT', 'READY', ...NODE_EXECUTION_STATUSES] as const
export type NodeStatus = typeof NODE_STATUSES[number]

export const NODE_TYPE_LABELS: Record<NodeType, string> = {
  BRIEF: '需求',
  CHARACTER: '人物',
  STORY: '剧情',
  BACKGROUND: '背景',
  ART_STYLE: '美术风格',
  SHOT: '分镜',
  IMAGE: '图片',
  VIDEO: '视频',
  RENDER: '成片',
}

export const NODE_STATUS_LABELS: Record<NodeStatus, string> = {
  DRAFT: '草稿',
  READY: '就绪',
  QUEUED: '排队中',
  RUNNING: '生成中',
  NEEDS_REVIEW: '待核对',
  SUCCEEDED: '已完成',
  FAILED: '失败',
  WAITING: '等待依赖',
  DISPATCHING: '提交中',
  REUSED: '复用结果',
  BLOCKED: '已阻断',
}

export const PORT_LABELS: Record<SourcePort | TargetPort, string> = {
  context: '上下文',
  image: '图片',
  video: '视频',
  referenceImage: '参考图',
  firstFrame: '首帧',
  lastFrame: '尾帧',
}

export const IMAGE_RESOLUTIONS = ['1K', '2K', '4K'] as const
export const IMAGE_ASPECT_RATIOS = [
  'match_input_image', '1:1', '2:3', '3:2', '3:4', '4:3', '4:5', '5:4', '9:16', '16:9', '21:9',
] as const
export const IMAGE_OUTPUT_FORMATS = ['jpg', 'png'] as const
export const IMAGE_PROVIDERS = ['openai', 'replicate', 'relay'] as const
/** 中转站模型别名单独校验，避免影响官方OpenAI模型约束。 */
export const RELAY_IMAGE_MODELS = [
  'gpt-image-2', 'gpt-image-2-2026-04-21',
  'gpt-image-2.5-flare', 'gpt-image-2.6-flare',
  'gpt-image-2.5-sunburst', 'gpt-image-2.6-sunburst',
] as const
export type ImageProvider = typeof IMAGE_PROVIDERS[number]

/** 官方与中转站使用相同图片协议，配置和任务渠道保持独立。 */
export function isDirectImageProvider(provider: unknown): boolean {
  return provider === 'openai' || provider === 'relay'
}

export function imageProviderLabel(provider: string): string {
  return provider === 'openai' ? 'OpenAI' : provider === 'relay' ? '中转站' : 'Replicate'
}

export function imageModelLabel(model: Pick<ImageModelConfiguration, 'provider' | 'model'>): string {
  return isDirectImageProvider(model.provider)
    ? `GPT-Image-2（${imageProviderLabel(model.provider)}）` : 'Nano Banana Pro（Replicate）'
}

export interface WorkflowPosition {
  x: number
  y: number
}

export interface WorkflowViewport extends WorkflowPosition {
  zoom: number
}

/** 受管理的后端产物，仅使用后端提供的内容地址。 */
export interface WorkflowResult {
  type: WorkflowResultType
  id: string
  url: string
}

export interface ShotConfig {
  shotNumber?: number | null
  visualDescription?: string | null
  videoPrompt?: string | null
  durationSeconds?: number | null
}

export interface ImageConfig {
  provider?: ImageProvider | null
  model?: string | null
  resolution?: typeof IMAGE_RESOLUTIONS[number] | null
  aspectRatio?: typeof IMAGE_ASPECT_RATIOS[number] | null
  outputFormat?: typeof IMAGE_OUTPUT_FORMATS[number] | null
  assetId?: string | null
  referenceAssetIds?: string[] | null
}

/** 图片模型标识与提供商保持一致，实际可用模型由后端目录提供。 */
export function isSupportedImageModel(provider: string, model: string): boolean {
  if (model.length > 128) {
    return false
  }
  if (provider === 'openai') {
    return model === 'gpt-image-2' || model === 'gpt-image-2-2026-04-21'
  }
  if (provider === 'relay') {
    return RELAY_IMAGE_MODELS.includes(model as typeof RELAY_IMAGE_MODELS[number])
  }
  return provider === 'replicate'
    && /^[A-Za-z0-9][A-Za-z0-9._-]{0,63}\/[A-Za-z0-9][A-Za-z0-9._-]{0,63}$/.test(model)
}

/** 后端提供的图片能力；仅含可公开参数，不包含密钥与服务路径。 */
export interface ImageModelConfiguration {
  provider: string
  model: string | null
  configured: boolean
  configurationMessage: string | null
  quality: string | null
  resolutions: string[]
  aspectRatios: string[]
  outputFormats: string[]
  sizes: {
    resolution: string
    aspectRatio: string
    size: string | null
    blockedReason: string | null
  }[]
}

export interface VideoConfig {
  model?: VideoModel | null
  durationSeconds?: number | null
  resolution?: typeof VIDEO_RESOLUTIONS[number] | null
  aspectRatio?: typeof VIDEO_ASPECT_RATIOS[number] | null
  generateAudio?: boolean | null
  seed?: number | null
}

/** 保存协议中的六个节点创作字段，不包含执行缓存。 */
export interface WorkflowNodeInput {
  id: string
  type: NodeType
  title: string
  content: string
  position: WorkflowPosition
  config: Record<string, unknown>
}

export interface WorkflowNode extends WorkflowNodeInput {
  revision: number
  stale: boolean
  status: NodeStatus
  result: WorkflowResult | null
}

export interface WorkflowEdge {
  id: string
  source: string
  target: string
  sourceHandle: SourcePort | null
  targetHandle: TargetPort | null
}

/** 接受画布暂未明确选择的端口，保存前补全为协议端口。 */
export interface WorkflowConnection {
  source: string
  target: string
  sourceHandle?: SourcePort | null
  targetHandle?: TargetPort | null
}

export interface WorkflowFile {
  schemaVersion: 1
  name: string
  viewport: WorkflowViewport
  nodes: WorkflowNodeInput[]
  edges: WorkflowEdge[]
}

export interface WorkflowGraph extends Omit<WorkflowFile, 'nodes'> {
  id: string
  projectId: string
  revision: number
  updatedAt: string | null
  nodes: WorkflowNode[]
}

export interface SaveWorkflowInput extends WorkflowFile {
  expectedRevision: number
}

export interface ExecutionPreviewRequest {
  expectedRevision: number
  nodeKeys: string[]
  includeDependencies: boolean
  requestId?: string
  /** 仅覆盖本次计划中待生成节点的完整提示词，保留全文、换行和空白。 */
  promptOverrides?: Record<string, string>
}

export interface CreateExecutionRequest extends ExecutionPreviewRequest {
  requestId: string
}

export interface WorkflowInputReference {
  sourceKey: string
  port: TargetPort
  result: WorkflowResult | null
}

export interface WorkflowExecutionStep {
  nodeKey: string
  title: string
  type: NodeType
  model: string | null
  summary: string
  reusable: boolean
  blockedReason: string | null
  dependsOn: string[]
  prompt: string
  /** 最终提示词的实际字符数与本次模型限制；旧响应可不提供。 */
  promptLength?: number
  promptMinLength?: number
  promptMaxLength?: number
  inputs: WorkflowInputReference[]
  /** 后端已解析的只读生成参数，与本次执行快照一致。 */
  parameters?: Readonly<Record<string, unknown>>
}

export interface WorkflowExecutionPreview {
  workflowId: string
  revision: number
  steps: WorkflowExecutionStep[]
  imageTaskCount: number
  videoTaskCount: number
  renderTaskCount: number
  blockedReasons: string[]
}

export interface WorkflowNodeExecution {
  id: string
  nodeKey: string
  type: NodeType
  nodeRevision: number
  title: string
  status: NodeExecutionStatus
  taskType: WorkflowResultType | null
  taskId: string | null
  result: WorkflowResult | null
  errorMessage: string | null
}

export interface WorkflowExecution {
  id: string
  workflowId: string
  workflowRevision: number
  requestId: string
  status: ExecutionStatus
  createdAt: string
  updatedAt: string
  nodeExecutions: WorkflowNodeExecution[]
}

/** 指定历史节点绑定的原任务，不包含密钥或本机文件路径。 */
export interface WorkflowTaskDetail {
  type: WorkflowResultType
  id: string
  provider: string | null
  model: string | null
  status: string
  predictionId: string | null
  createdAt: string
  updatedAt: string
  errorMessage: string | null
  result: WorkflowResult | null
}

export interface WorkflowNodeExecutionDetail {
  executionId: string
  workflowId: string
  workflowRevision: number
  node: WorkflowNodeExecution
  createdAt: string
  updatedAt: string
  provider: string | null
  model: string | null
  prompt: string | null
  parameters: Record<string, string | number | boolean>
  task: WorkflowTaskDetail | null
  result: WorkflowResult | null
  taskMessage: string | null
  canCloseReview: boolean
  closureBlockedReason: string | null
}

export interface CloseNodeReviewRequest {
  resultChecked: boolean
  expectedTaskUpdatedAt: string
}

export interface NodeResultSource {
  executionId: string
  nodeExecutionId: string
}

export interface SelectNodeResultRequest extends NodeResultSource {
  expectedRevision: number
}

/** 来源模型取自真实生成任务，复用历史不冒充新的模型成果。 */
export interface WorkflowResultCandidate extends NodeResultSource {
  nodeKey: string
  nodeRevision: number | null
  title: string
  createdAt: string | null
  provider: string | null
  model: string | null
  reused: boolean
  result: WorkflowResult | null
  selected: boolean
  selectable: boolean
  unavailableReason: string | null
}

export interface WorkflowDownload {
  blob: Blob
  filename: string
}

export type WorkflowExportFormat = 'json' | 'markdown'
