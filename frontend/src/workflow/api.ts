import type {
  CreateExecutionRequest,
  ExecutionPreviewRequest,
  SaveWorkflowInput,
  WorkflowDownload,
  WorkflowExecution,
  WorkflowExecutionPreview,
  WorkflowExportFormat,
  WorkflowGraph,
  ImageModelConfiguration,
  WorkflowNodeExecutionDetail,
  WorkflowTaskDetail,
  WorkflowNodeExecution,
  CloseNodeReviewRequest,
  SelectNodeResultRequest,
  WorkflowResultCandidate,
} from './types'
import {
  IMAGE_ASPECT_RATIOS,
  IMAGE_OUTPUT_FORMATS,
  IMAGE_PROVIDERS,
  isDirectImageProvider,
  IMAGE_RESOLUTIONS,
  isSupportedImageModel,
  NODE_TYPES,
  NODE_EXECUTION_STATUSES,
} from './types'
import { normalizeGraph, normalizeWorkflowResult, toGraphInput } from './graph'

export class WorkflowApiError extends Error {
  constructor(public readonly status: number, message: string) {
    super(message)
    this.name = 'WorkflowApiError'
  }
}

const LOGICAL_KEY = /^[A-Za-z0-9_-]{1,80}$/

async function request(path: string, init?: RequestInit): Promise<Response> {
  const response = await fetch(`/api${path}`, init)
  if (!response.ok) {
    let message = `请求失败（HTTP ${response.status}）`
    try {
      const error = await response.json() as unknown
      if (error !== null && typeof error === 'object' && 'message' in error
        && typeof error.message === 'string' && error.message.trim() !== '') {
        message = error.message
      }
    } catch {
      // 非 JSON 错误体使用 HTTP 状态提供的中文回退提示。
    }
    throw new WorkflowApiError(response.status, message)
  }
  return response
}

async function requestJson<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await request(path, init)
  return response.json() as Promise<T>
}

function json(method: string, body: unknown): RequestInit {
  return {
    method,
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  }
}

function workflowPath(id: string): string {
  return `/workflows/${encodeURIComponent(id)}`
}

function checkRevision(revision: number): void {
  if (!Number.isSafeInteger(revision) || revision < 1) {
    throw new Error('必须提供有效的工作流版本条件')
  }
}

function graphBody(input: SaveWorkflowInput, importing = false): SaveWorkflowInput {
  checkRevision(input.expectedRevision)
  const options = { keepResults: false, allowExternalReferences: importing }
  return toGraphInput(normalizeGraph(input, options), input.expectedRevision, options)
}

function executionBody(input: ExecutionPreviewRequest, creating = false): ExecutionPreviewRequest {
  checkRevision(input.expectedRevision)
  if (!Array.isArray(input.nodeKeys) || input.nodeKeys.length < 1 || input.nodeKeys.length > 500
    || input.nodeKeys.some((key) => typeof key !== 'string' || !LOGICAL_KEY.test(key))
    || new Set(input.nodeKeys).size !== input.nodeKeys.length || typeof input.includeDependencies !== 'boolean') {
    throw new Error('必须选择有效且不重复的节点，并明确是否包含依赖')
  }
  if ((creating && input.requestId === undefined)
    || (input.requestId !== undefined && (typeof input.requestId !== 'string' || !LOGICAL_KEY.test(input.requestId)))) {
    throw new Error('必须使用有效且可复用的执行确认标识')
  }
  const overrides = input.promptOverrides
  if (overrides !== undefined) {
    if (overrides === null || typeof overrides !== 'object' || Array.isArray(overrides)
      || ![Object.prototype, null].includes(Object.getPrototypeOf(overrides))
      || Object.keys(overrides).length > 500
      || Object.entries(overrides).some(([key, value]) => !LOGICAL_KEY.test(key) || typeof value !== 'string')) {
      throw new Error('提示词覆盖必须使用有效节点标识和字符串全文')
    }
  }
  return {
    expectedRevision: input.expectedRevision,
    nodeKeys: [...input.nodeKeys],
    includeDependencies: input.includeDependencies,
    ...(input.requestId === undefined ? {} : { requestId: input.requestId }),
    ...(overrides === undefined ? {} : { promptOverrides: { ...overrides } }),
  }
}

function normalizePreview(preview: WorkflowExecutionPreview): WorkflowExecutionPreview {
  return {
    ...preview,
    steps: preview.steps.map((step) => ({
      ...step,
      inputs: step.inputs.map((input) => ({ ...input, result: normalizeWorkflowResult(input.result) })),
    })),
  }
}

function normalizeExecution(execution: WorkflowExecution): WorkflowExecution {
  return {
    ...execution,
    nodeExecutions: execution.nodeExecutions.map((node) => ({
      ...node,
      result: normalizeWorkflowResult(node.result, node.type),
    })),
  }
}

function normalizeNodeDetail(value: unknown, executionId: string, nodeId: string): WorkflowNodeExecutionDetail {
  const invalid = (): never => { throw new Error('原任务详情响应无效，请刷新状态') }
  const object = (input: unknown): Record<string, unknown> => {
    if (input === null || typeof input !== 'object' || Array.isArray(input)) return invalid()
    return input as Record<string, unknown>
  }
  const text = (input: unknown, maximum: number, nullable = false): string | null => {
    if (nullable && input === null) return null
    if (typeof input !== 'string' || input.length > maximum) return invalid()
    return input
  }
  const identifier = (input: unknown, nullable = false): string | null => {
    const value = text(input, 100, nullable)
    return value === null || /^[A-Za-z0-9_-]{1,100}$/.test(value) ? value : invalid()
  }
  const revision = (input: unknown): number => {
    return typeof input === 'number' && Number.isSafeInteger(input) && input > 0 ? input : invalid()
  }
  const timestamp = (input: unknown): string => {
    const value = text(input, 80)!
    return Number.isFinite(Date.parse(value)) ? value : invalid()
  }
  const data = object(value)
  const rawNode = object(data.node)
  if (data.executionId !== executionId || rawNode.id !== nodeId
    || !NODE_TYPES.includes(rawNode.type as typeof NODE_TYPES[number])
    || !NODE_EXECUTION_STATUSES.includes(rawNode.status as typeof NODE_EXECUTION_STATUSES[number])
    || typeof data.canCloseReview !== 'boolean') return invalid()
  const node: WorkflowNodeExecution = {
    id: identifier(rawNode.id)!,
    nodeKey: identifier(rawNode.nodeKey)!,
    type: rawNode.type as WorkflowNodeExecution['type'],
    nodeRevision: revision(rawNode.nodeRevision),
    title: text(rawNode.title, 500)!,
    status: rawNode.status as WorkflowNodeExecution['status'],
    taskType: rawNode.taskType === null ? null : rawNode.taskType as WorkflowNodeExecution['taskType'],
    taskId: identifier(rawNode.taskId, true),
    errorMessage: text(rawNode.errorMessage, 255, true),
    result: normalizeWorkflowResult(rawNode.result, rawNode.type as WorkflowNodeExecution['type']),
  }
  if (node.taskType !== null && !['IMAGE', 'VIDEO', 'RENDER'].includes(node.taskType)) return invalid()
  let task: WorkflowTaskDetail | null = null
  if (data.task !== null) {
    const input = object(data.task)
    if (input.id !== node.taskId || input.type !== node.taskType || input.type !== node.type) return invalid()
    const status = text(input.status, 32)!
    if (!/^[A-Z_]+$/.test(status)) return invalid()
    task = {
      type: input.type as WorkflowTaskDetail['type'],
      id: identifier(input.id)!,
      provider: text(input.provider, 128, true),
      model: text(input.model, 128, true),
      status,
      predictionId: identifier(input.predictionId, true),
      createdAt: timestamp(input.createdAt),
      updatedAt: timestamp(input.updatedAt),
      errorMessage: text(input.errorMessage, 255, true),
      result: normalizeWorkflowResult(input.result, input.type as WorkflowTaskDetail['type']),
    }
  }
  const rawParameters = object(data.parameters)
  const allowed = ['resolution', 'aspectRatio', 'outputFormat', 'size', 'quality', 'durationSeconds',
    'designDurationSeconds', 'generateAudio', 'seed', 'width', 'height', 'fps']
  const parameters: WorkflowNodeExecutionDetail['parameters'] = {}
  for (const [key, input] of Object.entries(rawParameters)) {
    if (!allowed.includes(key) || !((typeof input === 'string' && input.length <= 128)
      || typeof input === 'boolean' || (typeof input === 'number' && Number.isFinite(input)))) return invalid()
    parameters[key] = input
  }
  if (data.canCloseReview && (!task || node.status !== 'NEEDS_REVIEW'
    || task.type !== 'IMAGE' || !isDirectImageProvider(task.provider) || task.status !== 'SUBMITTING')) return invalid()
  return {
    executionId,
    workflowId: identifier(data.workflowId)!,
    workflowRevision: revision(data.workflowRevision),
    node,
    createdAt: timestamp(data.createdAt),
    updatedAt: timestamp(data.updatedAt),
    provider: text(data.provider, 128, true),
    model: text(data.model, 128, true),
    prompt: text(data.prompt, 20000, true),
    parameters,
    task,
    result: normalizeWorkflowResult(data.result, node.type),
    taskMessage: text(data.taskMessage, 255, true),
    canCloseReview: data.canCloseReview,
    closureBlockedReason: text(data.closureBlockedReason, 255, true),
  }
}

function nodeExecutionPath(executionId: string, nodeId: string): string {
  if (!LOGICAL_KEY.test(executionId) || !LOGICAL_KEY.test(nodeId)) {
    throw new Error('必须提供有效的历史执行与节点记录标识')
  }
  return `/workflow-executions/${encodeURIComponent(executionId)}/node-executions/${encodeURIComponent(nodeId)}`
}

function normalizeImageModel(value: unknown): ImageModelConfiguration {
  const invalid = () => { throw new Error('图片模型能力响应格式无效，请重新加载') }
  if (value === null || typeof value !== 'object' || Array.isArray(value)) {
    return invalid()
  }
  const data = value as Record<string, unknown>
  const text = (input: unknown, maximum: number, nullable = false): string | null => {
    if (nullable && input === null) return null
    if (typeof input !== 'string' || input.length > maximum) return invalid()
    return input
  }
  const choices = (input: unknown, allowed: readonly string[]): string[] => {
    if (!Array.isArray(input) || input.length < 1 || input.length > allowed.length
      || input.some((item) => typeof item !== 'string' || !allowed.includes(item))
      || new Set(input).size !== input.length) return invalid()
    return [...input]
  }
  if (typeof data.configured !== 'boolean' || !Array.isArray(data.sizes) || data.sizes.length > 33) {
    return invalid()
  }
  const sizes = data.sizes.map((input) => {
    if (input === null || typeof input !== 'object' || Array.isArray(input)) return invalid()
    const row = input as Record<string, unknown>
    const resolution = text(row.resolution, 16)!
    const aspectRatio = text(row.aspectRatio, 32)!
    const size = text(row.size, 16, true)
    if (!IMAGE_RESOLUTIONS.includes(resolution as typeof IMAGE_RESOLUTIONS[number])
      || !IMAGE_ASPECT_RATIOS.includes(aspectRatio as typeof IMAGE_ASPECT_RATIOS[number])
      || (size !== null && !/^[1-9][0-9]{1,3}x[1-9][0-9]{1,3}$/.test(size))) return invalid()
    return { resolution, aspectRatio, size, blockedReason: text(row.blockedReason, 500, true) }
  })
  if (new Set(sizes.map((row) => `${row.resolution}:${row.aspectRatio}`)).size !== sizes.length) return invalid()
  return {
    provider: text(data.provider, 80)!,
    model: text(data.model, 128, true),
    configured: data.configured,
    configurationMessage: text(data.configurationMessage, 500, true),
    quality: text(data.quality, 16, true),
    resolutions: choices(data.resolutions, IMAGE_RESOLUTIONS),
    aspectRatios: choices(data.aspectRatios, IMAGE_ASPECT_RATIOS),
    outputFormats: choices(data.outputFormats, IMAGE_OUTPUT_FORMATS),
    sizes,
  }
}

/** 图片配置单独读取，不参与画布保存或触发模型任务。 */
export async function getImageModelConfiguration(signal?: AbortSignal): Promise<ImageModelConfiguration> {
  return normalizeImageModel(await requestJson<unknown>('/image-models/current', signal ? { signal } : undefined))
}

/** 模型目录保留未配置项，读取能力不会修改草稿或发起生成。 */
export async function getImageModelConfigurations(signal?: AbortSignal): Promise<ImageModelConfiguration[]> {
  const value = await requestJson<unknown>('/image-models', signal ? { signal } : undefined)
  if (!Array.isArray(value) || value.length < 1 || value.length > IMAGE_PROVIDERS.length) {
    throw new Error('图片模型目录响应格式无效，请重新加载')
  }
  const models = value.map(normalizeImageModel)
  if (new Set(models.map((model) => model.provider)).size !== models.length
    || models.some((item) => !IMAGE_PROVIDERS.includes(item.provider as typeof IMAGE_PROVIDERS[number])
      || (item.model === null ? item.configured : !isSupportedImageModel(item.provider, item.model)))) {
    throw new Error('图片模型目录响应格式无效，请重新加载')
  }
  return models
}

function safeFilename(disposition: string | null, fallback: string, format: WorkflowExportFormat): string {
  const encoded = disposition?.match(/filename\*\s*=\s*UTF-8'[^']*'([^;]+)/i)?.[1]
  const plain = disposition?.match(/(?:^|;)\s*filename\s*=\s*(?:"([^"]*)"|([^;]*))/i)
  let filename = plain?.[1] ?? plain?.[2]?.trim() ?? ''
  if (encoded) {
    try {
      filename = decodeURIComponent(encoded.trim().replace(/^"|"$/g, ''))
    } catch {
      return fallback
    }
  }
  const extension = format === 'json' ? '.json' : '.md'
  if (filename.length < 1 || filename.length > 180 || filename !== filename.trim()
    || /[\\/:*?"<>|\u0000-\u001f\u007f]/.test(filename)
    || filename.startsWith('.') || /[. ]$/.test(filename)
    || /^(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\.|$)/i.test(filename)
    || !filename.toLowerCase().endsWith(extension)) {
    return fallback
  }
  return filename
}

async function exportWorkflow(id: string, format: WorkflowExportFormat): Promise<WorkflowDownload> {
  if (format !== 'json' && format !== 'markdown') {
    throw new Error('导出格式仅支持 json 或 markdown')
  }
  const response = await request(`${workflowPath(id)}/exports?format=${format}`)
  const safeId = LOGICAL_KEY.test(id) ? id : 'export'
  const fallback = `workflow-${safeId}.${format === 'json' ? 'json' : 'md'}`
  return {
    blob: await response.blob(),
    filename: safeFilename(response.headers.get('Content-Disposition'), fallback, format),
  }
}

/** 校验历史来源，不接受其他节点或伪造的产物地址。 */
function normalizeResultCandidates(value: unknown, key: string): WorkflowResultCandidate[] {
  if (!Array.isArray(value)) throw new Error('历史结果列表格式无效')
  const ids = new Set<string>()
  return value.map((item) => {
    if (!item || typeof item !== 'object' || Array.isArray(item)) throw new Error('历史结果记录格式无效')
    const data = item as Record<string, unknown>
    if (typeof data.executionId !== 'string' || !LOGICAL_KEY.test(data.executionId)
      || typeof data.nodeExecutionId !== 'string' || !LOGICAL_KEY.test(data.nodeExecutionId)
      || data.nodeKey !== key || ids.has(data.nodeExecutionId)
      || typeof data.title !== 'string' || data.title.length > 255
      || data.nodeRevision !== null && (!Number.isSafeInteger(data.nodeRevision) || Number(data.nodeRevision) < 1)
      || data.createdAt !== null && (typeof data.createdAt !== 'string' || !Number.isFinite(Date.parse(data.createdAt)))
      || typeof data.reused !== 'boolean' || typeof data.selected !== 'boolean' || typeof data.selectable !== 'boolean') {
      throw new Error('历史结果来源或状态无效')
    }
    for (const field of ['model', 'provider', 'unavailableReason']) {
      if (data[field] !== null && (typeof data[field] !== 'string' || String(data[field]).length > 512)) {
        throw new Error('历史结果说明格式无效')
      }
    }
    const result = normalizeWorkflowResult(data.result)
    if (result && result.type !== 'IMAGE' && result.type !== 'VIDEO') throw new Error('历史结果类型无效')
    if (data.selectable && !result) throw new Error('可选历史必须有托管结果')
    ids.add(data.nodeExecutionId)
    return { ...data, result } as unknown as WorkflowResultCandidate
  })
}

/** 所有操作只访问后端 REST API；预览不会顺带创建执行。 */
export const workflowApi = {
  async listWorkflows(projectId: string): Promise<WorkflowGraph[]> {
    const graphs = await requestJson<unknown[]>(`/projects/${encodeURIComponent(projectId)}/workflows`)
    return graphs.map((graph) => normalizeGraph(graph))
  },
  async createWorkflow(projectId: string, name: string): Promise<WorkflowGraph> {
    const response = await requestJson<unknown>(
      `/projects/${encodeURIComponent(projectId)}/workflows`,
      json('POST', { name }),
    )
    return normalizeGraph(response)
  },
  async getWorkflow(id: string): Promise<WorkflowGraph> {
    return normalizeGraph(await requestJson<unknown>(workflowPath(id)))
  },
  async listNodeResults(id: string, key: string, signal?: AbortSignal): Promise<WorkflowResultCandidate[]> {
    if (typeof id !== 'string' || typeof key !== 'string' || !LOGICAL_KEY.test(id) || !LOGICAL_KEY.test(key)) {
      throw new Error('工作流或节点标识无效')
    }
    const value = await requestJson<unknown>(
      `${workflowPath(id)}/nodes/${encodeURIComponent(key)}/result-candidates`, signal ? { signal } : undefined,
    )
    return normalizeResultCandidates(value, key)
  },
  async selectNodeResult(id: string, key: string, input: SelectNodeResultRequest): Promise<WorkflowGraph> {
    checkRevision(input.expectedRevision)
    if (typeof id !== 'string' || typeof key !== 'string' || !LOGICAL_KEY.test(id) || !LOGICAL_KEY.test(key)
      || typeof input.executionId !== 'string' || typeof input.nodeExecutionId !== 'string'
      || !LOGICAL_KEY.test(input.executionId) || !LOGICAL_KEY.test(input.nodeExecutionId)) {
      throw new Error('历史结果来源标识无效')
    }
    const value = await requestJson<unknown>(
      `${workflowPath(id)}/nodes/${encodeURIComponent(key)}/result-selections`,
      json('POST', {
        executionId: input.executionId, nodeExecutionId: input.nodeExecutionId, expectedRevision: input.expectedRevision,
      }),
    )
    const graph = normalizeGraph(value)
    const node = graph.nodes.find((item) => item.id === key)
    if (graph.id !== id || graph.revision < input.expectedRevision || !node
      || !['IMAGE', 'VIDEO'].includes(node.type) || !node.result || node.result.type !== node.type
      || node.status !== 'SUCCEEDED' || node.stale) {
      throw new Error('选用结果返回了不匹配的工作流或节点')
    }
    return graph
  },
  async saveWorkflow(id: string, input: SaveWorkflowInput): Promise<WorkflowGraph> {
    const response = await requestJson<unknown>(workflowPath(id), json('PUT', graphBody(input)))
    return normalizeGraph(response)
  },
  async importWorkflow(id: string, input: SaveWorkflowInput): Promise<WorkflowGraph> {
    const response = await requestJson<unknown>(`${workflowPath(id)}/imports`, json('POST', graphBody(input, true)))
    return normalizeGraph(response)
  },
  exportWorkflow,
  async previewExecution(id: string, input: ExecutionPreviewRequest): Promise<WorkflowExecutionPreview> {
    const response = await requestJson<WorkflowExecutionPreview>(
      `${workflowPath(id)}/execution-previews`,
      json('POST', executionBody(input)),
    )
    return normalizePreview(response)
  },
  async createExecution(id: string, input: CreateExecutionRequest): Promise<WorkflowExecution> {
    const response = await requestJson<WorkflowExecution>(
      `${workflowPath(id)}/executions`,
      json('POST', executionBody(input, true)),
    )
    return normalizeExecution(response)
  },
  async listExecutions(id: string): Promise<WorkflowExecution[]> {
    const executions = await requestJson<WorkflowExecution[]>(`${workflowPath(id)}/executions`)
    return executions.map(normalizeExecution)
  },
  async getExecution(id: string): Promise<WorkflowExecution> {
    return normalizeExecution(await requestJson<WorkflowExecution>(`/workflow-executions/${encodeURIComponent(id)}`))
  },
  async getNodeDetail(executionId: string, nodeId: string, signal?: AbortSignal): Promise<WorkflowNodeExecutionDetail> {
    const data = await requestJson<unknown>(nodeExecutionPath(executionId, nodeId), signal ? { signal } : undefined)
    return normalizeNodeDetail(data, executionId, nodeId)
  },
  async closeNodeReview(executionId: string, nodeId: string, input: CloseNodeReviewRequest): Promise<WorkflowNodeExecutionDetail> {
    if (input.resultChecked !== true || !Number.isFinite(Date.parse(input.expectedTaskUpdatedAt))) {
      throw new Error('请核对原任务的费用与结果，并刷新状态后再结束记录')
    }
    const data = await requestJson<unknown>(`${nodeExecutionPath(executionId, nodeId)}/closures`, json('POST', input))
    return normalizeNodeDetail(data, executionId, nodeId)
  },
}
