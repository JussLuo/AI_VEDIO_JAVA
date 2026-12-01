import type {
  CreateExecutionRequest,
  WorkflowExecutionPreview,
  WorkflowExecutionStep,
  WorkflowGraph,
  WorkflowNode,
  WorkflowPosition,
} from './types'
import { normalizeVideoConfig } from '../video-models'
import { markDescendantsStale } from './graph'

export interface WorkflowDraftState {
  graph: WorkflowGraph | null
  selectionVersion: number
  editVersion: number
  dirty: boolean
  conflict: boolean
  latestGraph: WorkflowGraph | null
}

export interface SaveTicket {
  workflowId: string
  selectionVersion: number
  editVersion: number
  graph: WorkflowGraph
}

export interface ExecutionSelection {
  nodeKeys: string[]
  includeDependencies: boolean
  requestId: string
  promptOverrides?: Record<string, string>
}

export interface ExecutionConfirmation {
  selectionVersion: number
  editVersion: number
  preview: WorkflowExecutionPreview
  request: CreateExecutionRequest
  /** 重试沿用当前配置，重新预览时仍要检查原节点的活动记录。 */
  retryNodeKey?: string
  invalidated?: boolean
  /** 提示词修改或重校验失败后，必须取得新的后端校验结果才能执行。 */
  promptValidationPending?: boolean
}

export type NodePatch = Partial<Pick<WorkflowNode, 'title' | 'content' | 'config'>>

export const EMPTY_DRAFT: WorkflowDraftState = {
  graph: null,
  selectionVersion: 0,
  editVersion: 0,
  dirty: false,
  conflict: false,
  latestGraph: null,
}

function nodeInput(node: WorkflowNode) {
  return { id: node.id, type: node.type, title: node.title, content: node.content, config: node.config }
}

function graphInput(graph: WorkflowGraph) {
  return {
    name: graph.name,
    viewport: graph.viewport,
    nodes: graph.nodes.map((node) => ({ ...nodeInput(node), position: node.position })),
    edges: graph.edges,
  }
}

function unchanged(first: unknown, second: unknown): boolean {
  return JSON.stringify(first) === JSON.stringify(second)
}

/** 运行态、选中态和尺寸测量不参与未保存判断。 */
export function editDraft(state: WorkflowDraftState, graph: WorkflowGraph): WorkflowDraftState {
  if (!state.graph || graph.id !== state.graph.id || unchanged(graphInput(state.graph), graphInput(graph))) {
    return state
  }
  return { ...state, graph, dirty: true, editVersion: state.editVersion + 1 }
}

export function captureSave(state: WorkflowDraftState): SaveTicket {
  if (!state.graph) {
    throw new Error('请先选择工作流')
  }
  return {
    workflowId: state.graph.id,
    selectionVersion: state.selectionVersion,
    editVersion: state.editVersion,
    graph: state.graph,
  }
}

export function ticketMatches(state: WorkflowDraftState, ticket: Pick<SaveTicket, 'workflowId' | 'selectionVersion'>): boolean {
  return state.graph?.id === ticket.workflowId && state.selectionVersion === ticket.selectionVersion
}

function affectedSinceSave(current: WorkflowGraph, saved: WorkflowGraph): Set<string> {
  const savedNodes = new Map(saved.nodes.map((node) => [node.id, node]))
  const keys = current.nodes
    .filter((node) => !unchanged(nodeInput(node), savedNodes.has(node.id) ? nodeInput(savedNodes.get(node.id)!) : null))
    .map((node) => node.id)
  for (const node of current.nodes) {
    const before = saved.edges.filter((edge) => edge.target === node.id)
    const after = current.edges.filter((edge) => edge.target === node.id)
    if (!unchanged(before, after)) {
      keys.push(node.id)
    }
  }
  const affected = new Set(keys)
  const pending = [...keys]
  while (pending.length > 0) {
    const source = pending.pop()!
    for (const edge of current.edges) {
      if (edge.source === source && !affected.has(edge.target)) {
        affected.add(edge.target)
        pending.push(edge.target)
      }
    }
  }
  return affected
}

/** 响应晚于后续编辑时仅推进基准版本，保留新的创作数据。 */
export function acceptSavedGraph(state: WorkflowDraftState, ticket: SaveTicket, graph: WorkflowGraph): WorkflowDraftState {
  if (!ticketMatches(state, ticket) || graph.id !== ticket.workflowId || graph.revision < state.graph!.revision) {
    return state
  }
  const latestGraph = state.latestGraph && state.latestGraph.revision > graph.revision ? state.latestGraph : null
  if (state.editVersion === ticket.editVersion) {
    return { ...state, graph, dirty: false, conflict: latestGraph !== null, latestGraph }
  }
  const affected = affectedSinceSave(state.graph!, ticket.graph)
  const serverNodes = new Map(graph.nodes.map((node) => [node.id, node]))
  const nodes = state.graph!.nodes.map((node) => {
    const serverNode = serverNodes.get(node.id)
    if (!serverNode) {
      return node
    }
    return affected.has(node.id)
      ? { ...node, revision: serverNode.revision }
      : {
        ...node,
        revision: serverNode.revision,
        result: serverNode.result,
        status: serverNode.status,
        stale: serverNode.stale,
      }
  })
  return {
    ...state,
    graph: { ...state.graph!, nodes, revision: graph.revision, updatedAt: graph.updatedAt },
    dirty: true,
    conflict: latestGraph !== null,
    latestGraph,
  }
}

export function selectDraft(state: WorkflowDraftState, graph: WorkflowGraph | null): WorkflowDraftState {
  return { ...EMPTY_DRAFT, graph, selectionVersion: state.selectionVersion + 1 }
}

/** 有草稿时服务器图仅作为可显式加载的最新版，不覆盖输入。 */
export function receiveServerGraph(state: WorkflowDraftState, graph: WorkflowGraph, selectionVersion: number): WorkflowDraftState {
  if (state.selectionVersion !== selectionVersion || state.graph?.id !== graph.id
    || graph.revision < state.graph.revision) {
    return state
  }
  if (state.dirty) {
    if (graph.revision <= state.graph.revision || (state.latestGraph && state.latestGraph.revision > graph.revision)) {
      return state
    }
    return { ...state, latestGraph: graph, conflict: true }
  }
  return { ...state, graph, latestGraph: null, conflict: false }
}

export function markSaveConflict(state: WorkflowDraftState, ticket: SaveTicket): WorkflowDraftState {
  return ticketMatches(state, ticket) ? { ...state, conflict: true } : state
}

/** 目录请求可能早于流程创建，当前服务端流程仍应保持可见。 */
export function mergeWorkflowCatalog(entries: WorkflowGraph[], active: WorkflowGraph | null, projectId: string): WorkflowGraph[] {
  return active?.projectId === projectId && !entries.some((entry) => entry.id === active.id)
    ? [active, ...entries] : entries
}

export function moveGraphNodes(graph: WorkflowGraph, positions: { id: string; position: WorkflowPosition }[]): WorkflowGraph {
  const changes = new Map(positions
    .filter((item) => Number.isFinite(item.position.x) && Number.isFinite(item.position.y))
    .map((item) => [item.id, item.position]))
  let moved = false
  const nodes = graph.nodes.map((node) => {
    const at = changes.get(node.id)
    if (!at || (at.x === node.position.x && at.y === node.position.y)) {
      return node
    }
    moved = true
    return { ...node, position: { ...at } }
  })
  return moved ? { ...graph, nodes } : graph
}

/** 切换模型和尾帧连线时同时修正参数，避免保存不兼容的组合。 */
function videoConfig(graph: WorkflowGraph, node: WorkflowNode, config: Record<string, unknown>) {
  const hasLastFrame = graph.edges.some((edge) => edge.target === node.id && edge.targetHandle === 'lastFrame')
  return normalizeVideoConfig(config, hasLastFrame)
}

export function updateNodeInGraph(graph: WorkflowGraph, id: string, patch: NodePatch): WorkflowGraph {
  const original = graph.nodes.find((node) => node.id === id)
  if (!original) {
    return graph
  }
  const config = { ...original.config, ...patch.config }
  if (original.type === 'IMAGE' && patch.config) {
    for (const field of ['provider', 'model']) {
      if (Object.prototype.hasOwnProperty.call(patch.config, field) && patch.config[field] === undefined) {
        delete config[field]
      }
    }
  }
  const updated = {
    ...original,
    ...patch,
    config: original.type === 'VIDEO' ? videoConfig(graph, original, config) : config,
  }
  if (unchanged(nodeInput(original), nodeInput(updated))) {
    return graph
  }
  return markDescendantsStale({ ...graph, nodes: graph.nodes.map((node) => node.id === id ? updated : node) }, [id])
}

export function deleteGraphItems(graph: WorkflowGraph, items: { nodes: string[]; edges: string[] }): WorkflowGraph {
  const nodeKeys = new Set(items.nodes)
  const edgeKeys = new Set(items.edges)
  const removed = graph.edges.filter((edge) => edgeKeys.has(edge.id) || nodeKeys.has(edge.source) || nodeKeys.has(edge.target))
  const affected = markDescendantsStale(graph, [...nodeKeys, ...removed.map((edge) => edge.target)])
  const nodes = affected.nodes.filter((node) => !nodeKeys.has(node.id))
  const edges = affected.edges.filter((edge) => !removed.includes(edge))
  return nodes.length === graph.nodes.length && edges.length === graph.edges.length ? graph : { ...affected, nodes, edges }
}

export function isGenerationNode(node: WorkflowNode): boolean {
  return node.type === 'IMAGE' || node.type === 'VIDEO' || node.type === 'RENDER'
}

export function createConfirmation(
  state: WorkflowDraftState,
  value: WorkflowExecutionPreview,
  selection: ExecutionSelection,
): ExecutionConfirmation {
  if (!state.graph || value.workflowId !== state.graph.id) {
    throw new Error('执行预览不属于当前工作流')
  }
  if (state.dirty || value.revision !== state.graph.revision) {
    throw new Error('工作流版本已变化，请保存并重新预览')
  }
  if (selection.nodeKeys.length < 1 || selection.nodeKeys.some((key) => {
    const node = state.graph!.nodes.find((item) => item.id === key)
    return !node || !isGenerationNode(node)
  })) {
    throw new Error('请选中图片、视频或成片节点')
  }
  return {
    selectionVersion: state.selectionVersion,
    editVersion: state.editVersion,
    preview: value,
    request: {
      expectedRevision: value.revision,
      ...selection,
      nodeKeys: [...selection.nodeKeys],
      ...(selection.promptOverrides === undefined ? {} : { promptOverrides: { ...selection.promptOverrides } }),
    },
  }
}

export function canConfirmExecution(state: WorkflowDraftState, value: ExecutionConfirmation): boolean {
  return state.graph?.id === value.preview.workflowId
    && value.invalidated !== true
    && value.promptValidationPending !== true
    && state.selectionVersion === value.selectionVersion
    && state.editVersion === value.editVersion
    && state.graph.revision === value.preview.revision
    && !state.dirty
    && !state.conflict
    && value.preview.blockedReasons.length === 0
    && value.preview.steps.length > 0
    && value.preview.steps.every((step) => !step.blockedReason)
}

/** 节点标识允许与对象原型属性同名，只有显式自有字段才是全文覆盖。 */
export function executionPrompt(value: ExecutionConfirmation, step: WorkflowExecutionStep): string {
  const overrides = value.request.promptOverrides
  return overrides && Object.prototype.hasOwnProperty.call(overrides, step.nodeKey)
    ? overrides[step.nodeKey] : step.prompt
}
