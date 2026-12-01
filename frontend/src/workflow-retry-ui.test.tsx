// @vitest-environment jsdom
import { act, createElement, useSyncExternalStore } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { ReactFlowProvider } from '@xyflow/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api } from './api'
import { workflowApi } from './workflow/api'
import { nodeRetryState } from './workflow/retry'
import { WorkflowSession } from './workflow/session'
import WorkflowInspector from './workflow/WorkflowInspector'
import WorkflowNodeCard from './workflow/WorkflowNodeCard'
import WorkflowNodeDetailDialog from './workflow/WorkflowNodeDetailDialog'
import WorkflowRunPanel, { type WorkflowRunPanelProps } from './workflow/WorkflowRunPanel'
import WorkflowWorkbench from './workflow/WorkflowWorkbench'
import type { WorkflowCanvasProps } from './workflow/WorkflowCanvas'
import type {
  CreateExecutionRequest,
  NodeExecutionStatus,
  WorkflowExecution,
  WorkflowExecutionPreview,
  WorkflowGraph,
  WorkflowNode,
  WorkflowNodeExecutionDetail,
} from './workflow/types'

const fixture = vi.hoisted(() => ({ session: null as WorkflowSession | null, canvas: null as WorkflowCanvasProps | null }))
vi.mock('./workflow/useWorkflow', () => ({
  useWorkflow: () => ({
    session: fixture.session!,
    snapshot: useSyncExternalStore(fixture.session!.subscribe, fixture.session!.getSnapshot),
    imageModel: null, imageModelError: null, imageModelLoading: false,
    imageModels: [], imageModelsError: null, imageModelsLoading: false,
  }),
}))
vi.mock('./use-video-models', () => ({ useVideoModels: () => ({ models: [], error: null, loading: false }) }))
vi.mock('./workflow/WorkflowCanvas', () => ({
  default: (props: WorkflowCanvasProps) => {
    fixture.canvas = props
    return createElement('div', { className: 'test-canvas' })
  },
  NODE_DRAG_MIME: 'application/x-jingxu-workflow-node',
}))

const timestamp = '2026-11-28T02:00:00Z'
const current: WorkflowNode = {
  id: 'target', type: 'VIDEO', title: '当前视频', content: '当前完整提示词',
  config: { model: 'rh-kling2.5-pro', durationSeconds: 5 }, position: { x: 0, y: 0 },
  status: 'FAILED', result: null, revision: 3, stale: false,
}
const graph: WorkflowGraph = {
  id: 'retry_flow', projectId: 'project1', revision: 4, schemaVersion: 1, name: '重试工作流',
  updatedAt: timestamp, viewport: { x: 0, y: 0, zoom: 1 }, nodes: [current], edges: [],
}

function history(status: NodeExecutionStatus = 'FAILED'): WorkflowExecution {
  return {
    id: 'old_batch', workflowId: graph.id, workflowRevision: 2, requestId: 'old_request',
    status: status === 'NEEDS_REVIEW' ? 'NEEDS_REVIEW' : status === 'RUNNING' ? 'RUNNING' : 'FAILED',
    createdAt: timestamp, updatedAt: timestamp, nodeExecutions: [{
      id: 'old_node', nodeKey: current.id, type: current.type, title: '旧视频', nodeRevision: 1,
      status, taskType: 'VIDEO', taskId: 'old_video', result: null, errorMessage: '旧任务失败说明',
    }],
  }
}

function detail(status: NodeExecutionStatus = 'FAILED'): WorkflowNodeExecutionDetail {
  return {
    executionId: 'old_batch', workflowId: graph.id, workflowRevision: 2, node: history(status).nodeExecutions[0],
    createdAt: timestamp, updatedAt: timestamp, provider: 'replicate', model: 'seedance-2.5',
    prompt: '旧提示词', parameters: { durationSeconds: 5 }, result: null,
    taskMessage: null, canCloseReview: status === 'NEEDS_REVIEW', closureBlockedReason: null,
    task: {
      type: 'VIDEO', id: 'old_video', provider: 'replicate', model: 'seedance-2.5', status: 'FAILED',
      predictionId: 'original_prediction', createdAt: timestamp, updatedAt: timestamp,
      errorMessage: '原任务失败说明', result: null,
    },
  }
}

let root: Root
let container: HTMLDivElement
beforeEach(() => {
  vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true)
  localStorage.clear()
  window.history.replaceState(null, '', '/')
  container = document.createElement('div')
  document.body.append(container)
  root = createRoot(container)
})
afterEach(async () => {
  await act(async () => root.unmount())
  container.remove()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

function button(label: string, scope: ParentNode = container): HTMLButtonElement {
  const value = [...scope.querySelectorAll('button')].find((item) =>
    item.getAttribute('aria-label') === label || item.textContent?.trim() === label)
  expect(value).toBeDefined()
  return value!
}

function card(node: WorkflowNode, retry = vi.fn(), disabled = false) {
  return createElement(WorkflowNodeCard, {
    id: node.id, type: 'workflow', data: {
      node, onRetry: retry, retryState: nodeRetryState(node, [], graph.id), retryDisabled: disabled,
    },
    selected: false, dragging: false, draggable: true, deletable: true, selectable: true,
    isConnectable: true, zIndex: 0, positionAbsoluteX: 0, positionAbsoluteY: 0,
  })
}

function panel(extra: Partial<WorkflowRunPanelProps> = {}) {
  return createElement(WorkflowRunPanel, {
    confirmation: null, histories: [history()], workflowId: graph.id, graph,
    collapsed: false, busy: false, canConfirm: false, onRetry: vi.fn(),
    onConfirm: vi.fn(), onCancel: vi.fn(), onRepreview: vi.fn(), onToggle: vi.fn(), ...extra,
  })
}

describe('重试入口的界面行为', () => {
  it('画布按钮只传目标节点，点击和按下事件不会冒泡为画布操作', async () => {
    const retry = vi.fn()
    const click = vi.fn()
    const pointer = vi.fn()
    const keydown = vi.fn()
    await act(async () => root.render(createElement(ReactFlowProvider, null,
      createElement('div', { onClick: click, onPointerDown: pointer, onKeyDown: keydown }, card(current, retry)),
    )))
    const control = button('重试 当前视频')
    expect(control.classList.contains('nodrag')).toBe(true)
    expect(control.classList.contains('nopan')).toBe(true)
    await act(async () => {
      control.dispatchEvent(new Event('pointerdown', { bubbles: true }))
      control.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))
      control.click()
    })
    expect(retry).toHaveBeenCalledExactlyOnceWith('target')
    expect(click).not.toHaveBeenCalled()
    expect(pointer).not.toHaveBeenCalled()
    expect(keydown).not.toHaveBeenCalled()
    await act(async () => root.render(createElement(ReactFlowProvider, null, card(current, retry, true))))
    expect(button('重试 当前视频').disabled).toBe(true)
    await act(async () => button('重试 当前视频').click())
    expect(retry).toHaveBeenCalledOnce()
  })

  it.each(['SUCCEEDED', 'RUNNING', 'QUEUED', 'NEEDS_REVIEW'] as const)(
    '当前 %s 节点卡不提供重试', async (status) => {
      await act(async () => root.render(createElement(ReactFlowProvider, null, card({ ...current, status }))))
      expect(container.querySelector('.wf-retry-button')).toBeNull()
    },
  )

  it('节点属性在修正失败配置后保留重试，活动历史和忙碌状态会禁用', async () => {
    const retry = vi.fn()
    const repaired: WorkflowGraph = { ...graph, nodes: [{ ...current, status: 'READY', stale: true }] }
    const props = {
      graph: repaired, selectedNodeId: current.id, onChange: vi.fn(), onDelete: vi.fn(),
      onRetry: retry, histories: [history()],
    }
    await act(async () => root.render(createElement(WorkflowInspector, props)))
    await act(async () => button('重试 当前视频').click())
    expect(retry).toHaveBeenCalledExactlyOnceWith('target')
    expect(container.textContent).toContain('按当前配置重试')
    await act(async () => root.render(createElement(WorkflowInspector, { ...props, retryDisabled: true })))
    expect(button('重试 当前视频').disabled).toBe(true)
    await act(async () => root.render(createElement(WorkflowInspector, {
      ...props, graph, histories: [history('NEEDS_REVIEW')],
    })))
    expect(button('重试 当前视频').disabled).toBe(true)
    expect(button('重试 当前视频').title).toContain('核对费用与结果')
  })

  it('失败历史调用重试目标，原错误仍可见且不直接创建任务', async () => {
    const retry = vi.fn()
    const create = vi.spyOn(workflowApi, 'createExecution')
    await act(async () => root.render(panel({ onRetry: retry })))
    expect(container.textContent).toContain('旧任务失败说明')
    await act(async () => button('重试 旧视频').click())
    expect(retry).toHaveBeenCalledExactlyOnceWith('target')
    expect(create).not.toHaveBeenCalled()
  })

  it.each(['SUCCEEDED', 'RUNNING', 'NEEDS_REVIEW'] as const)(
    '当前节点已经 %s 时，旧失败历史的重试被禁用', async (status) => {
      const retry = vi.fn()
      await act(async () => root.render(panel({
        graph: { ...graph, nodes: [{ ...current, status }] }, onRetry: retry,
      })))
      expect(button('重试 旧视频').disabled).toBe(true)
      await act(async () => button('重试 旧视频').click())
      expect(retry).not.toHaveBeenCalled()
    },
  )

  it('删除节点或改成另一种类型后，历史重试不可用并说明原因', async () => {
    await act(async () => root.render(panel({ graph: { ...graph, nodes: [] } })))
    expect(button('重试 旧视频').disabled).toBe(true)
    expect(button('重试 旧视频').title).toContain('已删除')
    await act(async () => root.render(panel({ graph: { ...graph, nodes: [{ ...current, type: 'IMAGE' }] } })))
    expect(button('重试 旧视频').disabled).toBe(true)
    expect(button('重试 旧视频').title).toContain('类型已变化')
  })

  it('原任务详情重试会先关闭详情，预览失败时工作台提示不会被遮挡', async () => {
    vi.spyOn(workflowApi, 'getNodeDetail').mockResolvedValue(detail())
    const retry = vi.fn()
    await act(async () => root.render(panel({ onRetry: retry })))
    await act(async () => button('查看 旧视频 的原任务详情').click())
    const dialog = container.querySelector('.wf-task-dialog')!
    expect(dialog.textContent).toContain('Seedance 2.5')
    expect(dialog.textContent).toContain('重试使用当前节点配置')
    await act(async () => button('重试 旧视频', dialog).click())
    expect(retry).toHaveBeenCalledExactlyOnceWith('target')
    expect(container.querySelector('.wf-task-dialog')).toBeNull()
  })

  it('详情刷新中禁用重试，待核对的原记录只提供核对处理', async () => {
    let resolve!: (value: WorkflowNodeExecutionDetail) => void
    const waiting = new Promise<WorkflowNodeExecutionDetail>((yes) => { resolve = yes })
    const get = vi.spyOn(workflowApi, 'getNodeDetail').mockResolvedValueOnce(detail()).mockReturnValueOnce(waiting)
    const props = {
      workflowId: graph.id, executionId: 'old_batch', node: history().nodeExecutions[0],
      currentNode: current, histories: [history()], onClose: vi.fn(), onRetry: vi.fn(),
    }
    await act(async () => root.render(createElement(WorkflowNodeDetailDialog, props)))
    await act(async () => button('刷新状态').click())
    expect(button('重试 旧视频').disabled).toBe(true)
    await act(async () => resolve(detail()))
    expect(button('重试 旧视频').disabled).toBe(false)
    get.mockResolvedValue(detail('NEEDS_REVIEW'))
    await act(async () => button('刷新状态').click())
    expect(container.querySelector('.wf-retry-button')).toBeNull()
    expect(container.textContent).toContain('结束本地待核对记录')
  })
})

describe('工作台重试的完整接入', () => {
  it('属性与画布入口打开真实确认窗口，确认后新批次出现且旧失败保留', async () => {
    vi.spyOn(api, 'listProjects').mockResolvedValue([])
    const check = vi.fn(async () => ({
      workflowId: graph.id, revision: 4, imageTaskCount: 0, videoTaskCount: 1, renderTaskCount: 0,
      blockedReasons: [], steps: [{
        nodeKey: current.id, title: current.title, type: 'VIDEO', model: 'rh-kling2.5-pro',
        summary: '按当前配置生成', reusable: false, blockedReason: null, dependsOn: [],
        prompt: current.content, inputs: [], parameters: current.config,
      }],
    } satisfies WorkflowExecutionPreview))
    const create = vi.fn(async (_id: string, request: CreateExecutionRequest) => ({
      ...history('QUEUED'), id: 'new_batch', requestId: request.requestId, status: 'QUEUED',
      createdAt: '2026-11-28T03:00:00Z', updatedAt: '2026-11-28T03:00:00Z',
      nodeExecutions: [{ ...history('QUEUED').nodeExecutions[0], id: 'new_node', title: current.title }],
    } satisfies WorkflowExecution))
    let sequence = 0
    const session = new WorkflowSession({
      ...workflowApi, getWorkflow: async () => graph, listExecutions: async () => [history()],
      previewExecution: check, createExecution: create,
    }, () => `retry_${++sequence}`)
    fixture.session = session
    session.selectGraph(graph)
    session.selectNodes(['target'])
    await session.poll()
    await act(async () => root.render(createElement(WorkflowWorkbench)))
    await act(async () => button('重试 当前视频').click())
    expect(container.querySelector('#wf-execution-title')!.textContent).toBe('重试前确认')
    expect(container.textContent).toContain('可灵 2.5')
    expect(container.textContent).toContain('本次重试使用当前节点配置')
    expect(create).not.toHaveBeenCalled()
    expect(fixture.canvas!.retryDisabled).toBe(true)
    await act(async () => button('取消').click())
    expect(container.querySelector('#wf-execution-title')).toBeNull()
    await act(async () => fixture.canvas!.onRetry!('target'))
    expect(check).toHaveBeenCalledTimes(2)
    expect(session.getSnapshot().selectedNodeKeys).toEqual(['target'])
    await act(async () => button('确认执行').click())
    expect(create).toHaveBeenCalledOnce()
    expect(session.getSnapshot().histories.map((item) => item.id)).toEqual(['new_batch', 'old_batch'])
    expect(container.querySelector('#wf-execution-title')).toBeNull()
    expect(button('重试 当前视频').disabled).toBe(true)
    expect(button('重试 旧视频').disabled).toBe(true)
    expect(container.textContent).toContain('旧任务失败说明')
  })
})
