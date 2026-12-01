import { DEFAULT_VIDEO_MODEL, videoParameterOptions, videoConfigError, isVideoModel } from '../video-models'
import {
  IMAGE_ASPECT_RATIOS,
  IMAGE_OUTPUT_FORMATS,
  IMAGE_PROVIDERS,
  IMAGE_RESOLUTIONS,
  isSupportedImageModel,
  NODE_STATUSES,
  NODE_TYPES,
  NODE_TYPE_LABELS,
  VIDEO_ASPECT_RATIOS,
  VIDEO_MODELS,
  VIDEO_RESOLUTIONS,
  type NodeStatus,
  type NodeType,
  type SaveWorkflowInput,
  type SourcePort,
  type TargetPort,
  type WorkflowConnection,
  type WorkflowEdge,
  type WorkflowGraph,
  type WorkflowNode,
  type WorkflowNodeInput,
  type WorkflowPosition,
  type WorkflowResult,
} from './types'

const LOGICAL_KEY = /^[A-Za-z0-9_-]{1,80}$/
const SOURCE_PORTS: readonly string[] = ['context', 'image', 'video']
const TARGET_PORTS: readonly string[] = ['context', 'referenceImage', 'firstFrame', 'lastFrame', 'video']
const CONFIG_FIELDS: Partial<Record<NodeType, readonly string[]>> = {
  SHOT: ['shotNumber', 'visualDescription', 'videoPrompt', 'durationSeconds'],
  IMAGE: ['provider', 'model', 'resolution', 'aspectRatio', 'outputFormat', 'assetId', 'referenceAssetIds'],
  VIDEO: ['model', 'durationSeconds', 'resolution', 'aspectRatio', 'generateAudio', 'seed'],
}

export interface NormalizeGraphOptions {
  /** 文件导入不接受运行缓存；后端读取默认保留安全结果。 */
  keepResults?: boolean
  /** 后端导入允许连线引用目标工作流中已存在的节点。 */
  allowExternalReferences?: boolean
}

export type WorkflowChange = 'creative' | 'position'

function outputPort(type: NodeType): SourcePort | null {
  if (type === 'IMAGE') {
    return 'image'
  }
  if (type === 'VIDEO') {
    return 'video'
  }
  return type === 'RENDER' ? null : 'context'
}

function inputPorts(type: NodeType): readonly TargetPort[] {
  if (type === 'IMAGE') {
    return ['context', 'referenceImage']
  }
  if (type === 'VIDEO') {
    return ['context', 'firstFrame', 'lastFrame', 'referenceImage']
  }
  return type === 'RENDER' ? ['video'] : ['context']
}

function inputKind(port: TargetPort): SourcePort {
  if (port === 'context' || port === 'video') {
    return port
  }
  return 'image'
}

function omittedPort(port: unknown): boolean {
  return port === null || port === undefined || (typeof port === 'string' && port.trim() === '')
}

function portsFor(graph: WorkflowGraph, connection: WorkflowConnection) {
  const source = graph.nodes.find((item) => item.id === connection.source)
  const target = graph.nodes.find((item) => item.id === connection.target)
  if (!source || !target) {
    throw new Error('连线的来源或目标节点不存在')
  }
  const output = outputPort(source.type)
  if (output === null) {
    throw new Error('成片节点没有输出端口')
  }
  const sourceHandle = omittedPort(connection.sourceHandle) ? output : connection.sourceHandle
  const defaultInput = output === 'image'
    ? (target.type === 'IMAGE' ? 'referenceImage' : 'firstFrame')
    : output
  const targetHandle = omittedPort(connection.targetHandle) ? defaultInput : connection.targetHandle
  if (sourceHandle !== output || !targetHandle || !inputPorts(target.type).includes(targetHandle)
    || inputKind(targetHandle) !== output) {
    throw new Error('节点类型与连线端口不匹配')
  }
  return { sourceHandle: output, targetHandle }
}

function createsCycle(graph: WorkflowGraph, connection: WorkflowConnection): boolean {
  const outgoing = new Map<string, string[]>()
  for (const existing of graph.edges) {
    const targets = outgoing.get(existing.source) ?? []
    targets.push(existing.target)
    outgoing.set(existing.source, targets)
  }
  const pending = [connection.target]
  const visited = new Set<string>()
  while (pending.length > 0) {
    const current = pending.pop()!
    if (current === connection.source) {
      return true
    }
    if (!visited.has(current)) {
      visited.add(current)
      pending.push(...(outgoing.get(current) ?? []))
    }
  }
  return false
}

/** 返回画布连线被拒绝的中文原因；最终校验仍由后端执行。 */
export function connectionValidationError(graph: WorkflowGraph, connection: WorkflowConnection): string | null {
  if (connection.source === connection.target) {
    return '节点不能连接自身'
  }
  if (graph.edges.length >= 1000) {
    return '工作流最多保存 1000 条连线'
  }
  try {
    const ports = portsFor(graph, connection)
    const target = graph.nodes.find((item) => item.id === connection.target)!
    const incoming = graph.edges
      .filter((item) => item.target === connection.target)
      .map((item) => ({ ...item, ...portsFor(graph, item) }))
    if (incoming.some((item) => item.source === connection.source
      && item.sourceHandle === ports.sourceHandle && item.targetHandle === ports.targetHandle)) {
      return '相同端口之间不能重复连线'
    }
    if (target.type === 'VIDEO' && ports.sourceHandle === 'image') {
      if (incoming.some((item) => item.targetHandle === ports.targetHandle)) {
        return '视频每个首帧、尾帧和参考图端口最多连接一个来源'
      }
      const usesReference = incoming.some((item) => item.targetHandle === 'referenceImage')
      const usesFrames = incoming.some((item) =>
        item.targetHandle === 'firstFrame' || item.targetHandle === 'lastFrame',
      )
      if ((ports.targetHandle === 'referenceImage' && usesFrames)
        || (ports.targetHandle !== 'referenceImage' && usesReference)) {
        return '首尾帧与参考图模式互斥'
      }
    }
    if (target.type === 'IMAGE' && ports.targetHandle === 'referenceImage') {
      const selected = target.config.referenceAssetIds
      const referenceCount = incoming.filter((item) => item.targetHandle === 'referenceImage').length
        + (Array.isArray(selected) ? selected.length : 0)
      if (referenceCount >= 14) {
        return '图片最多使用 14 张参考图'
      }
    }
    return createsCycle(graph, connection) ? '工作流连线不能形成环' : null
  } catch (error) {
    return error instanceof Error ? error.message : '工作流连线无效'
  }
}

export function canConnect(graph: WorkflowGraph, connection: WorkflowConnection): boolean {
  return connectionValidationError(graph, connection) === null
}

/** 使用显式 UUID，避免画布库组合节点标识导致连线逻辑键超长。 */
export function createEdge(graph: WorkflowGraph, connection: WorkflowConnection): WorkflowEdge {
  const error = connectionValidationError(graph, connection)
  if (error) {
    throw new Error(error)
  }
  return {
    id: crypto.randomUUID(),
    source: connection.source,
    target: connection.target,
    ...portsFor(graph, connection),
  }
}

function record(value: unknown, label: string): Record<string, unknown> {
  if (value === null || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error(`${label}结构无效`)
  }
  const prototype = Object.getPrototypeOf(value)
  if (prototype !== Object.prototype && prototype !== null) {
    throw new Error(`${label}必须为普通 JSON 对象`)
  }
  return value as Record<string, unknown>
}

function text(value: unknown, label: string, maxLength = 10000): string {
  if (typeof value !== 'string' || value.length > maxLength) {
    throw new Error(`${label}必须为文本且不能超过 ${maxLength} 字符`)
  }
  return value
}

function logicalKey(value: unknown, label: string): string {
  if (typeof value !== 'string' || !LOGICAL_KEY.test(value)) {
    throw new Error(`${label}逻辑键只能包含 1 到 80 个字母、数字、下划线或连字符`)
  }
  return value
}

function integer(
  value: unknown,
  label: string,
  minimum = 1,
  maximum = Number.MAX_SAFE_INTEGER,
): number {
  if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < minimum || value > maximum) {
    throw new Error(`${label}配置数值必须为允许范围内的安全整数`)
  }
  return value
}

function choice(value: unknown, choices: readonly string[], label = '节点配置'): string {
  if (typeof value !== 'string' || !choices.includes(value)) {
    throw new Error(`${label}值不支持`)
  }
  return value
}

function position(value: unknown): WorkflowPosition {
  const data = record(value, '节点坐标')
  if (typeof data.x !== 'number' || typeof data.y !== 'number'
    || !Number.isFinite(data.x) || !Number.isFinite(data.y)) {
    throw new Error('节点坐标必须提供且为有限数')
  }
  return { x: data.x, y: data.y }
}

function configValue(type: NodeType, field: string, value: unknown): unknown {
  if (value === null) {
    return null
  }
  switch (field) {
    case 'shotNumber':
      return integer(value, '分镜编号', 1, 2147483647)
    case 'durationSeconds':
      return integer(value, '时长', 1, type === 'SHOT' ? 60 : 30)
    case 'visualDescription':
    case 'videoPrompt':
      return text(value, '节点配置文本')
    case 'resolution':
      return choice(value, type === 'IMAGE' ? IMAGE_RESOLUTIONS : VIDEO_RESOLUTIONS)
    case 'aspectRatio':
      return choice(value, type === 'IMAGE' ? IMAGE_ASPECT_RATIOS : VIDEO_ASPECT_RATIOS)
    case 'outputFormat':
      return choice(value, IMAGE_OUTPUT_FORMATS)
    case 'model':
      return type === 'IMAGE' ? text(value, '图片模型配置', 128) : choice(value, VIDEO_MODELS)
    case 'provider':
      return choice(value, IMAGE_PROVIDERS, '图片提供商配置')
    case 'assetId':
      return logicalKey(value, '素材')
    case 'referenceAssetIds':
      if (!Array.isArray(value) || value.length > 14) {
        throw new Error('参考图配置必须为最多 14 个受管理资源标识组成的列表')
      }
      return Array.from(value, (id) => logicalKey(id, '参考素材'))
    case 'generateAudio':
      if (typeof value !== 'boolean') {
        throw new Error('音频生成配置开关必须为布尔值')
      }
      return value
    case 'seed':
      return integer(value, '随机种子', Number.MIN_SAFE_INTEGER)
    default:
      throw new Error('节点配置包含不支持的字段')
  }
}

function configFor(type: NodeType, value: unknown): Record<string, unknown> {
  const input = value === null || value === undefined ? {} : record(value, '节点配置')
  const allowed = CONFIG_FIELDS[type] ?? []
  const normalized: Record<string, unknown> = {}
  for (const field of Reflect.ownKeys(input)) {
    if (typeof field !== 'string' || !allowed.includes(field)) {
      throw new Error('节点配置包含不支持的字段')
    }
    normalized[field] = configValue(type, field, input[field])
  }
  if (type === 'IMAGE') {
    const hasProvider = normalized.provider !== undefined && normalized.provider !== null
    const hasModel = normalized.model !== undefined && normalized.model !== null
    if (hasProvider !== hasModel) {
      throw new Error('图片提供商和模型配置必须同时选择或同时跟随默认')
    }
    if (hasProvider && !isSupportedImageModel(String(normalized.provider), String(normalized.model))) {
      throw new Error('图片模型配置与提供商不匹配或格式不支持')
    }
  }
  if (type === 'VIDEO') {
    if (isVideoModel(normalized.model)) {
      const error = videoConfigError(normalized.model, normalized)
      if (error) throw new Error(error)
    }
  }
  return normalized
}

function draftStatus(node: WorkflowNodeInput): NodeStatus {
  if (node.content.trim() !== '') {
    return 'READY'
  }
  const config = node.config
  return node.type === 'SHOT' && typeof config.shotNumber === 'number'
    && typeof config.durationSeconds === 'number'
    && typeof config.visualDescription === 'string' && config.visualDescription.trim() !== ''
    && typeof config.videoPrompt === 'string' && config.videoPrompt.trim() !== '' ? 'READY' : 'DRAFT'
}

/** 检查产物仅指向同源后端内容资源，供后端响应和执行面板复用。 */
export function normalizeWorkflowResult(value: unknown, nodeType?: NodeType): WorkflowResult | null {
  if (value === null || value === undefined) {
    return null
  }
  const result = record(value, '运行结果')
  const type = choice(result.type, ['IMAGE', 'VIDEO', 'RENDER'], '运行结果类型') as WorkflowResult['type']
  const id = logicalKey(result.id, '运行结果')
  const prefixes = { IMAGE: '/api/assets/', VIDEO: '/api/video-tasks/', RENDER: '/api/renders/' }
  if ((nodeType !== undefined && type !== nodeType) || result.url !== `${prefixes[type]}${id}/content`) {
    throw new Error('运行结果类型或托管内容地址无效')
  }
  return { type, id, url: result.url as string }
}

function normalizeNode(value: unknown, keepResults: boolean): WorkflowNode {
  const input = record(value, '节点')
  const type = choice(input.type, NODE_TYPES, '节点类型') as NodeType
  const draft: WorkflowNodeInput = {
    id: logicalKey(input.id, '节点'),
    type,
    title: text(input.title, '节点标题', 255),
    content: input.content === null || input.content === undefined ? '' : text(input.content, '节点正文'),
    position: position(input.position),
    config: configFor(type, input.config),
  }
  const status = keepResults && input.status !== undefined
    ? choice(input.status, NODE_STATUSES) as NodeStatus : draftStatus(draft)
  if (keepResults && input.stale !== undefined && typeof input.stale !== 'boolean') {
    throw new Error('节点失效标记必须为布尔值')
  }
  return {
    ...draft,
    revision: keepResults && input.revision !== undefined ? integer(input.revision, '节点版本') : 1,
    stale: keepResults ? input.stale === true : false,
    status,
    result: keepResults ? normalizeWorkflowResult(input.result, type) : null,
  }
}

function normalizeEdge(value: unknown): WorkflowEdge {
  const input = record(value, '连线')
  const sourceHandle = omittedPort(input.sourceHandle) ? null : choice(input.sourceHandle, SOURCE_PORTS) as SourcePort
  const targetHandle = omittedPort(input.targetHandle) ? null : choice(input.targetHandle, TARGET_PORTS) as TargetPort
  return {
    id: logicalKey(input.id, '连线'),
    source: logicalKey(input.source, '连线来源'),
    target: logicalKey(input.target, '连线目标'),
    sourceHandle,
    targetHandle,
  }
}

function normalizeEdges(value: unknown[], graph: WorkflowGraph, allowExternal: boolean): WorkflowEdge[] {
  const keys = new Set<string>()
  for (const data of value) {
    const edge = normalizeEdge(data)
    if (keys.has(edge.id)) {
      throw new Error('连线逻辑键重复')
    }
    keys.add(edge.id)
    if (edge.source === edge.target) {
      throw new Error('节点不能连接自身')
    }
    const hasEndpoints = graph.nodes.some((item) => item.id === edge.source)
      && graph.nodes.some((item) => item.id === edge.target)
    if (!hasEndpoints && allowExternal) {
      graph.edges.push(edge)
      continue
    }
    if (allowExternal) {
      graph.edges.push({ ...edge, ...portsFor(graph, edge) })
      continue
    }
    const error = connectionValidationError(graph, edge)
    if (error) {
      throw new Error(error)
    }
    graph.edges.push({ ...edge, ...portsFor(graph, edge) })
  }
  return graph.edges
}

/** 校验共享 JSON 图；后端导出缺少的只读字段仅补为本地草稿默认值。 */
export function normalizeGraph(value: unknown, options: NormalizeGraphOptions = {}): WorkflowGraph {
  const input = record(value, '工作流')
  if (input.schemaVersion !== 1) {
    throw new Error('工作流格式版本仅支持数值 1')
  }
  const name = text(input.name, '工作流名称', 255)
  if (name.trim() === '') {
    throw new Error('工作流名称不能为空')
  }
  const viewport = record(input.viewport, '视口')
  const coordinates = position(viewport)
  if (typeof viewport.zoom !== 'number' || !Number.isFinite(viewport.zoom)
    || viewport.zoom < 0.1 || viewport.zoom > 4) {
    throw new Error('视口缩放比例须在 0.1 到 4 之间')
  }
  if (!Array.isArray(input.nodes)) {
    throw new Error('工作流必须提供节点列表')
  }
  if (!Array.isArray(input.edges)) {
    throw new Error('工作流必须提供连线列表')
  }
  if (input.nodes.length > 500 || input.edges.length > 1000) {
    throw new Error('工作流最多保存 500 个节点和 1000 条连线')
  }
  const nodes = input.nodes.map((item) => normalizeNode(item, options.keepResults !== false))
  const nodeKeys = new Set<string>()
  const shotNumbers = new Set<number>()
  for (const node of nodes) {
    if (nodeKeys.has(node.id)) {
      throw new Error('节点逻辑键重复')
    }
    nodeKeys.add(node.id)
    if (node.type === 'SHOT' && typeof node.config.shotNumber === 'number') {
      if (shotNumbers.has(node.config.shotNumber)) {
        throw new Error('分镜编号重复')
      }
      shotNumbers.add(node.config.shotNumber)
    }
  }
  const updatedAt = input.updatedAt === null || input.updatedAt === undefined
    ? null : text(input.updatedAt, '工作流更新时间', 128)
  if (updatedAt !== null && Number.isNaN(Date.parse(updatedAt))) {
    throw new Error('工作流更新时间无效')
  }
  const revision = input.revision !== undefined ? input.revision : input.expectedRevision
  const graph: WorkflowGraph = {
    schemaVersion: 1,
    id: input.id === undefined || input.id === '' ? '' : logicalKey(input.id, '工作流'),
    projectId: input.projectId === undefined || input.projectId === '' ? '' : logicalKey(input.projectId, '项目'),
    name,
    revision: integer(revision === undefined ? 1 : revision, '工作流版本'),
    updatedAt,
    viewport: { ...coordinates, zoom: viewport.zoom },
    nodes,
    edges: [],
  }
  graph.edges = normalizeEdges(input.edges, graph, options.allowExternalReferences === true)
  return graph
}

/** 从浏览器读取的 UTF-8 JSON 文本导入创作数据，不恢复任何运行缓存。 */
export function parseWorkflowFile(fileText: string): WorkflowGraph {
  let parsed: unknown
  try {
    parsed = JSON.parse(fileText.replace(/^\uFEFF/, '')) as unknown
  } catch {
    throw new Error('工作流文件不是有效的 JSON')
  }
  return normalizeGraph(parsed, { keepResults: false })
}

/** 创建稳定的保存协议输入，显式排除版本缓存、状态、结果和项目元数据。 */
export function toGraphInput(graph: WorkflowGraph, revision = graph.revision, options: NormalizeGraphOptions = {}) {
  const normalized = normalizeGraph(graph, { ...options, keepResults: false })
  const input: SaveWorkflowInput = {
    schemaVersion: 1,
    expectedRevision: integer(revision, '工作流版本'),
    name: normalized.name,
    viewport: normalized.viewport,
    nodes: normalized.nodes.map((node) => ({
      id: node.id,
      type: node.type,
      title: node.title,
      content: node.content,
      position: node.position,
      config: node.config,
    })),
    edges: normalized.edges,
  }
  return input
}

/** 创作修改同步标记当前节点及后代；拖动位置只改变几何信息。 */
export function markDescendantsStale(graph: WorkflowGraph, keys: readonly string[], change: WorkflowChange = 'creative') {
  if (change === 'position') {
    return graph
  }
  const affected = new Set(keys.filter((key) => graph.nodes.some((node) => node.id === key)))
  const pending = [...affected]
  while (pending.length > 0) {
    const source = pending.pop()!
    for (const edge of graph.edges) {
      if (edge.source === source && !affected.has(edge.target)) {
        affected.add(edge.target)
        pending.push(edge.target)
      }
    }
  }
  return {
    ...graph,
    nodes: graph.nodes.map((node) => affected.has(node.id)
      ? { ...node, stale: true, status: draftStatus(node) } : node),
  }
}

/** 创建有合法默认参数的空白节点，逻辑键在拖动和编辑时保持不变。 */
export function createNode(type: NodeType, at: WorkflowPosition, existing: readonly WorkflowNode[]): WorkflowNode {
  choice(type, NODE_TYPES, '节点类型')
  const config: Record<string, unknown> = {}
  if (type === 'SHOT') {
    const numbers = existing
      .filter((node) => node.type === 'SHOT' && typeof node.config.shotNumber === 'number')
      .map((node) => node.config.shotNumber as number)
    let shotNumber = Math.max(0, ...numbers) + 1
    if (shotNumber > 2147483647) {
      const used = new Set(numbers)
      shotNumber = 1
      while (used.has(shotNumber) && shotNumber <= 2147483647) {
        shotNumber++
      }
    }
    Object.assign(config, {
      shotNumber: integer(shotNumber, '分镜编号', 1, 2147483647),
      visualDescription: '',
      videoPrompt: '',
      durationSeconds: 5,
    })
  } else if (type === 'IMAGE') {
    Object.assign(config, { resolution: '1K', aspectRatio: '16:9', outputFormat: 'jpg' })
  } else if (type === 'VIDEO') {
    const defaults = videoParameterOptions(DEFAULT_VIDEO_MODEL)
    Object.assign(config, {
      model: DEFAULT_VIDEO_MODEL,
      durationSeconds: defaults.defaultDuration,
      resolution: defaults.defaultResolution,
      aspectRatio: defaults.defaultAspectRatio,
      generateAudio: defaults.supportsAudioControl,
    })
  }
  let id = `${type.toLowerCase()}_${crypto.randomUUID()}`
  while (existing.some((node) => node.id === id)) {
    id = `${type.toLowerCase()}_${crypto.randomUUID()}`
  }
  return {
    id,
    type,
    title: NODE_TYPE_LABELS[type],
    content: '',
    position: position(at),
    config,
    revision: 1,
    stale: false,
    status: 'DRAFT',
    result: null,
  }
}
