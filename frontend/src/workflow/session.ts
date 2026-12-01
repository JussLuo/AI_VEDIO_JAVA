import { WorkflowApiError, workflowApi } from './api'
import { parseWorkflowFile, toGraphInput } from './graph'
import { creativeSnapshot, restoreCreativeGraph, sameCreativeGraph, type WorkflowCreativeSnapshot } from './history'
import { nodeRetryState } from './retry'
import {
  EMPTY_DRAFT,
  acceptSavedGraph,
  canConfirmExecution,
  captureSave,
  createConfirmation,
  editDraft,
  executionPrompt,
  isGenerationNode,
  markSaveConflict,
  receiveServerGraph,
  selectDraft,
  ticketMatches,
  type ExecutionConfirmation,
  type SaveTicket,
  type WorkflowDraftState,
} from './state'
import type { NodeResultSource, WorkflowDownload, WorkflowExecution, WorkflowExportFormat, WorkflowGraph } from './types'

export type WorkflowOperation = 'saving' | 'previewing' | 'submitting' | 'importing' | 'loading' | 'exporting' | 'selectingResult'

export interface WorkflowSessionSnapshot {
  canUndo: boolean
  draft: WorkflowDraftState
  selectedNodeKeys: string[]
  histories: WorkflowExecution[]
  confirmation: ExecutionConfirmation | null
  operation: WorkflowOperation | null
  error: string
  message: string
  syncError: string
}

interface OperationScope extends Pick<SaveTicket, 'workflowId' | 'selectionVersion'> {
  lifecycleVersion: number
  operationVersion: number
  confirmationVersion?: number
}

function errorMessage(cause: unknown): string {
  return cause instanceof Error ? cause.message : '操作失败，请稍后重试'
}

function mergeHistories(current: WorkflowExecution[], incoming: WorkflowExecution[]): WorkflowExecution[] {
  const entries = new Map(current.map((execution) => [execution.id, execution]))
  for (const execution of incoming) {
    const previous = entries.get(execution.id)
    if (!previous || Date.parse(execution.updatedAt) >= Date.parse(previous.updatedAt)) {
      entries.set(execution.id, execution)
    }
  }
  return [...entries.values()].sort((first, second) => Date.parse(second.createdAt) - Date.parse(first.createdAt))
}

/** 管理一张画布的草稿与异步操作，响应必须匹配流程和生命周期。 */
export class WorkflowSession {
  private snapshot: WorkflowSessionSnapshot = {
    canUndo: false,
    draft: EMPTY_DRAFT,
    selectedNodeKeys: [],
    histories: [],
    confirmation: null,
    operation: null,
    error: '',
    message: '',
    syncError: '',
  }

  private readonly listeners = new Set<() => void>()
  private lifecycleVersion = 0
  private operationVersion = 0
  private confirmationVersion = 0
  private readonly undoHistory: WorkflowCreativeSnapshot[] = []
  private editGroup: string | null = null
  private groupRecorded = false

  constructor(private readonly client = workflowApi, private readonly newRequestId: () => string = () => crypto.randomUUID()) {}

  getSnapshot = () => this.snapshot

  subscribe = (listener: () => void) => {
    this.listeners.add(listener)
    return () => this.listeners.delete(listener)
  }

  private publish(patch: Partial<WorkflowSessionSnapshot>): void {
    this.snapshot = { ...this.snapshot, ...patch }
    this.snapshot.canUndo = this.undoHistory.length > 0 && !this.snapshot.operation
      && !this.snapshot.draft.conflict && this.snapshot.draft.graph !== null
    for (const listener of this.listeners) {
      listener()
    }
  }

  private scope(): OperationScope {
    const ticket = captureSave(this.snapshot.draft)
    return {
      workflowId: ticket.workflowId,
      selectionVersion: ticket.selectionVersion,
      lifecycleVersion: this.lifecycleVersion,
      operationVersion: this.operationVersion,
    }
  }

  private isCurrent(scope: OperationScope): boolean {
    return scope.lifecycleVersion === this.lifecycleVersion
      && ticketMatches(this.snapshot.draft, scope)
      && (scope.confirmationVersion === undefined || scope.confirmationVersion === this.confirmationVersion)
  }

  private async run<T>(operation: WorkflowOperation, action: (scope: OperationScope) => Promise<T>): Promise<T | null> {
    if (this.snapshot.operation) {
      return null
    }
    if (!this.snapshot.draft.graph) {
      this.publish({ error: '请先选择或新建工作流' })
      return null
    }
    const ticket = captureSave(this.snapshot.draft)
    this.operationVersion++
    const scope = this.scope()
    if (operation === 'previewing') {
      scope.confirmationVersion = ++this.confirmationVersion
    }
    this.publish({ operation, error: '', message: '' })
    try {
      const result = await action(scope)
      return this.isCurrent(scope) ? result : null
    } catch (cause) {
      if (this.isCurrent(scope)) {
        const conflict = cause instanceof WorkflowApiError && cause.status === 409 && operation !== 'submitting'
        this.publish({
          error: conflict ? `${errorMessage(cause)}。请加载最新版后继续。` : errorMessage(cause),
          ...(conflict ? { draft: markSaveConflict(this.snapshot.draft, ticket) } : {}),
        })
      }
      return null
    } finally {
      if (this.isCurrent(scope) && this.operationVersion === scope.operationVersion) {
        this.publish({ operation: null })
      }
    }
  }

  selectGraph(graph: WorkflowGraph | null): void {
    this.undoHistory.length = 0
    this.endEditGroup()
    this.operationVersion++
    this.confirmationVersion++
    this.publish({
      draft: selectDraft(this.snapshot.draft, graph),
      selectedNodeKeys: [],
      histories: [],
      confirmation: null,
      operation: null,
      error: '',
      message: '',
      syncError: '',
    })
  }

  editGraph(graph: WorkflowGraph): void {
    if (this.snapshot.operation === 'importing' || this.snapshot.operation === 'loading'
      || this.snapshot.operation === 'selectingResult') {
      return
    }
    const draft = editDraft(this.snapshot.draft, graph)
    if (draft !== this.snapshot.draft) {
      const current = this.snapshot.draft.graph
      if (current && !sameCreativeGraph(current, graph)) {
        this.recordUndo(current)
      }
      this.publish({ draft, message: '' })
    }
  }

  beginEditGroup(key: string): void {
    if (this.editGroup !== key) {
      this.editGroup = key
      this.groupRecorded = false
    }
  }

  endEditGroup(): void {
    this.editGroup = null
    this.groupRecorded = false
  }

  private recordUndo(graph: WorkflowGraph): void {
    if (this.editGroup && this.groupRecorded) {
      return
    }
    this.undoHistory.push(creativeSnapshot(graph))
    if (this.undoHistory.length > 100) {
      this.undoHistory.shift()
    }
    this.groupRecorded = this.editGroup !== null
  }

  undo(): void {
    const graph = this.snapshot.draft.graph
    if (!graph || !this.snapshot.canUndo) {
      return
    }
    const previous = this.undoHistory.pop()
    if (!previous) {
      return
    }
    this.endEditGroup()
    this.confirmationVersion++
    const restored = restoreCreativeGraph(graph, previous)
    const existing = new Set(restored.nodes.map((node) => node.id))
    this.publish({
      draft: editDraft(this.snapshot.draft, restored),
      selectedNodeKeys: this.snapshot.selectedNodeKeys.filter((key) => existing.has(key)),
      confirmation: null,
      error: '',
      message: '已撤销上一次编辑，请保存工作流',
    })
  }

  selectNodes(keys: string[]): void {
    const existing = new Set(this.snapshot.draft.graph?.nodes.map((node) => node.id))
    const selectedNodeKeys = [...new Set(keys)].filter((key) => existing.has(key))
    if (JSON.stringify(selectedNodeKeys) !== JSON.stringify(this.snapshot.selectedNodeKeys)) {
      this.publish({ selectedNodeKeys })
    }
  }

  /** 内部保存不另设忙碌状态，供预览、导入和导出等待同一份图。 */
  private async persist(scope: OperationScope): Promise<WorkflowGraph | null> {
    if (!this.isCurrent(scope)) {
      return null
    }
    const draft = this.snapshot.draft
    if (draft.conflict) {
      throw new Error('当前工作流存在版本冲突，请加载最新版后继续')
    }
    if (!draft.dirty) {
      return draft.graph
    }
    const ticket = captureSave(draft)
    const graph = await this.client.saveWorkflow(ticket.workflowId, toGraphInput(ticket.graph))
    if (!this.isCurrent(scope)) {
      return null
    }
    const next = acceptSavedGraph(this.snapshot.draft, ticket, graph)
    this.publish({ draft: next })
    return next.dirty ? null : next.graph
  }

  async save(): Promise<void> {
    await this.run('saving', async (scope) => {
      const graph = await this.persist(scope)
      if (this.isCurrent(scope)) {
        this.publish({ message: graph ? `已保存工作流 · 版本 ${graph.revision}` : '已保存上一份修改，新的编辑仍保留在草稿中' })
      }
    })
  }

  /** 先保存创作输入再选用成果，旧响应不能替换其他工作流或更新后的图。 */
  async selectHistoricalResult(key: string, source: NodeResultSource): Promise<void> {
    const selectionVersion = this.snapshot.draft.selectionVersion
    const lifecycleVersion = this.lifecycleVersion
    const applied = await this.run('selectingResult', async (scope) => {
      const graph = await this.persist(scope)
      if (!graph || !this.isCurrent(scope)) return false
      const node = graph.nodes.find((item) => item.id === key)
      if (!node || !['IMAGE', 'VIDEO'].includes(node.type)) throw new Error('请选择当前图片或视频节点')
      const ticket = captureSave(this.snapshot.draft)
      const saved = await this.client.selectNodeResult(scope.workflowId, key, {
        ...source, expectedRevision: graph.revision,
      })
      if (!this.isCurrent(scope)) return false
      if (saved.id !== scope.workflowId) throw new Error('选用结果不属于当前工作流')
      if (saved.revision < this.snapshot.draft.graph!.revision) {
        throw new WorkflowApiError(409, '选用结果后工作流已有更新，请重新读取当前结果')
      }
      this.confirmationVersion++
      this.endEditGroup()
      this.publish({
        draft: acceptSavedGraph(this.snapshot.draft, ticket, saved),
        confirmation: null,
        message: '已采用历史结果，相关下游需要更新后再使用。',
      })
      return true
    })
    if (!applied && this.snapshot.draft.selectionVersion === selectionVersion
      && this.lifecycleVersion === lifecycleVersion) {
      throw new Error(this.snapshot.error || '历史结果未能采用，请刷新状态后再试')
    }
  }

  async prepareExecution(includeDependencies: boolean, nodeKeys = this.snapshot.selectedNodeKeys): Promise<void> {
    await this.previewSelection(includeDependencies, nodeKeys, null)
  }

  /** 重试创建新的预览和批次，原失败任务保持历史终态。 */
  async retryNode(key: string): Promise<void> {
    if (this.snapshot.operation || this.snapshot.confirmation) {
      return
    }
    const graph = this.snapshot.draft.graph
    const state = nodeRetryState(graph?.nodes.find((node) => node.id === key), this.snapshot.histories, graph?.id ?? '')
    if (!state.canRetry) {
      this.publish({ error: state.reason })
      return
    }
    await this.previewSelection(true, [key], null, key)
  }

  private async previewSelection(
    includeDependencies: boolean,
    nodeKeys: string[],
    previous: ExecutionConfirmation | null,
    retryNodeKey = previous?.retryNodeKey,
  ): Promise<void> {
    const selected = this.snapshot.draft.graph?.nodes
      .filter((node) => nodeKeys.includes(node.id) && isGenerationNode(node))
      .map((node) => node.id) ?? []
    if (selected.length < 1) {
      this.publish({ error: '请先选中图片、视频或成片节点' })
      return
    }
    await this.run('previewing', async (scope) => {
      this.publish({
        confirmation: previous ? { ...previous, promptValidationPending: true } : null,
      })
      if (retryNodeKey) {
        const [latest, histories] = await Promise.all([
          this.client.getWorkflow(scope.workflowId),
          this.client.listExecutions(scope.workflowId),
        ])
        if (!this.isCurrent(scope)) {
          return
        }
        const mergedHistories = mergeHistories(this.snapshot.histories, histories)
        this.publish({
          draft: receiveServerGraph(this.snapshot.draft, latest, scope.selectionVersion),
          histories: mergedHistories,
        })
        const state = nodeRetryState(
          latest.nodes.find((node) => node.id === retryNodeKey), mergedHistories, scope.workflowId,
        )
        if (!state.canRetry) {
          throw new Error(state.reason)
        }
      } else if (!this.snapshot.draft.dirty) {
        const latest = await this.client.getWorkflow(scope.workflowId)
        if (!this.isCurrent(scope)) {
          return
        }
        this.publish({ draft: receiveServerGraph(this.snapshot.draft, latest, scope.selectionVersion) })
      }
      const graph = await this.persist(scope)
      if (!graph) {
        if (this.isCurrent(scope)) {
          throw new Error('保存期间又有新的编辑，请再次保存后预览')
        }
        return
      }
      if (retryNodeKey) {
        const state = nodeRetryState(
          graph.nodes.find((node) => node.id === retryNodeKey), this.snapshot.histories, scope.workflowId,
        )
        if (!state.canRetry) {
          throw new Error(state.reason)
        }
      }
      const request = {
        nodeKeys: selected,
        includeDependencies,
        requestId: previous && previous.request.expectedRevision === graph.revision
          && JSON.stringify(previous.request.nodeKeys) === JSON.stringify(selected)
          ? previous.request.requestId : this.newRequestId(),
        expectedRevision: graph.revision,
        ...(previous?.request.promptOverrides === undefined
          ? {} : { promptOverrides: { ...previous.request.promptOverrides } }),
      }
      if (!this.isCurrent(scope)) {
        return
      }
      if (previous) {
        this.publish({ confirmation: { ...previous, request, promptValidationPending: true } })
      }
      const preview = await this.client.previewExecution(scope.workflowId, request)
      if (this.isCurrent(scope)) {
        this.publish({
          confirmation: {
            ...createConfirmation(this.snapshot.draft, preview, request),
            ...(retryNodeKey ? { retryNodeKey } : {}),
          },
        })
      }
    })
  }

  /** 只编辑本次执行的最终全文，不修改节点创作数据或自动截断。 */
  updateExecutionPrompt(nodeKey: string, prompt: string): void {
    const confirmation = this.snapshot.confirmation
    if (!confirmation || this.snapshot.operation || typeof prompt !== 'string') {
      return
    }
    const step = confirmation.preview.steps.find((item) => item.nodeKey === nodeKey)
    if (!step || step.reusable || (step.type !== 'IMAGE' && step.type !== 'VIDEO')) {
      return
    }
    const current = executionPrompt(confirmation, step)
    if (current === prompt) {
      return
    }
    this.publish({
      confirmation: {
        ...confirmation,
        promptValidationPending: true,
        request: {
          ...confirmation.request,
          requestId: this.newRequestId(),
          promptOverrides: { ...confirmation.request.promptOverrides, [nodeKey]: prompt },
        },
      },
      error: '',
      message: '',
    })
  }

  async confirmExecution(): Promise<void> {
    const confirmation = this.snapshot.confirmation
    if (this.snapshot.operation) {
      return
    }
    if (!confirmation || !canConfirmExecution(this.snapshot.draft, confirmation)) {
      this.publish({ error: '当前预览无法执行，请修正输入并重新预览' })
      return
    }
    await this.run('submitting', async (scope) => {
      try {
        const execution = await this.client.createExecution(scope.workflowId, confirmation.request)
        if (this.isCurrent(scope)) {
          this.publish({
            histories: mergeHistories(this.snapshot.histories, [execution]),
            confirmation: null,
            message: '执行批次已提交，可在下方查看进度',
          })
        }
      } catch (cause) {
        if (this.isCurrent(scope) && cause instanceof WorkflowApiError && cause.status === 409) {
          this.publish({ confirmation: { ...confirmation, invalidated: true } })
          throw new Error(`${cause.message}。请重新预览后再确认。`)
        }
        throw cause
      }
    })
  }

  cancelPreview(): void {
    if (this.snapshot.operation !== 'submitting') {
      this.confirmationVersion++
      if (this.snapshot.operation === 'previewing') {
        this.operationVersion++
      }
      this.publish({
        confirmation: null,
        ...(this.snapshot.operation === 'previewing' ? { operation: null } : {}),
        error: '',
      })
    }
  }

  async repreview(): Promise<void> {
    const confirmation = this.snapshot.confirmation
    if (confirmation) {
      const request = confirmation.request
      await this.previewSelection(request.includeDependencies, request.nodeKeys, confirmation)
    }
  }

  async poll(): Promise<void> {
    if (!this.snapshot.draft.graph) {
      return
    }
    const scope = this.scope()
    const results = await Promise.allSettled([
      this.client.getWorkflow(scope.workflowId),
      this.client.listExecutions(scope.workflowId),
    ])
    if (!this.isCurrent(scope)) {
      return
    }
    const [graph, histories] = results
    const errors = results.filter((result) => result.status === 'rejected')
      .map((result) => errorMessage((result as PromiseRejectedResult).reason))
    this.publish({
      ...(graph.status === 'fulfilled'
        ? { draft: receiveServerGraph(this.snapshot.draft, graph.value, scope.selectionVersion) } : {}),
      ...(histories.status === 'fulfilled'
        ? { histories: mergeHistories(this.snapshot.histories, histories.value) } : {}),
      syncError: errors.length > 0 ? `状态同步暂时失败：${errors.join('；')}` : '',
    })
  }

  invalidate(): void {
    this.lifecycleVersion++
  }

  async importText(text: string): Promise<void> {
    await this.run('importing', async (scope) => {
      const imported = parseWorkflowFile(text)
      const graph = await this.persist(scope)
      if (!graph || !this.isCurrent(scope)) {
        return
      }
      const ticket = captureSave(this.snapshot.draft)
      const saved = await this.client.importWorkflow(scope.workflowId, toGraphInput(imported, graph.revision))
      if (this.isCurrent(scope)) {
        if (!sameCreativeGraph(graph, saved)) {
          this.endEditGroup()
          this.recordUndo(graph)
          this.endEditGroup()
        }
        this.publish({
          draft: acceptSavedGraph(this.snapshot.draft, ticket, saved),
          confirmation: null,
          message: `已导入工作流 · ${saved.nodes.length} 个节点`,
        })
      }
    })
  }

  async reloadLatest(): Promise<void> {
    await this.run('loading', async (scope) => {
      const latest = await this.client.getWorkflow(scope.workflowId)
      if (this.isCurrent(scope)) {
        this.selectGraph(latest)
        this.publish({ message: `已加载最新版 · 版本 ${latest.revision}` })
      }
    })
  }

  async exportFile(format: WorkflowExportFormat): Promise<WorkflowDownload | null> {
    return this.run('exporting', async (scope) => {
      const graph = await this.persist(scope)
      if (!graph) {
        throw new Error('保存期间又有新的编辑，请再次保存后导出')
      }
      return this.client.exportWorkflow(scope.workflowId, format)
    })
  }
}
