// @vitest-environment jsdom
import { act, createElement, useEffect, useSyncExternalStore } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { canvasWheelViewport } from './workflow/canvasState'
import { isWorkflowUndoEvent } from './workflow/history'
import { WorkflowSession } from './workflow/session'
import { createExampleWorkflow } from './workflow/templates'
import WorkflowCanvas, { type WorkflowCanvasProps } from './workflow/WorkflowCanvas'
import type { WorkflowFlowNode } from './workflow/WorkflowNodeCard'
import type { WorkflowExecution, WorkflowGraph } from './workflow/types'

const flow = vi.hoisted(() => ({ setViewport: vi.fn(async () => true) }))
const canvasProps = vi.hoisted(() => ({ current: {} as Record<string, unknown> }))
vi.mock('@xyflow/react', async () => {
  const actual = await vi.importActual<Record<string, unknown>>('@xyflow/react')
  return {
    ...actual,
    ReactFlow: (props: Record<string, unknown>) => {
      canvasProps.current = props
      useEffect(() => { (props.onInit as (instance: unknown) => void)(flow) }, [])
      return createElement('div', { className: 'fake-flow' },
        createElement('div', { className: 'fake-pane' }), props.children as React.ReactNode)
    },
    Background: () => null,
    Panel: ({ children, className }: { children: React.ReactNode; className: string }) =>
      createElement('div', { className }, children),
    MiniMap: () => createElement('svg', { className: 'react-flow__minimap' }),
  }
})

let root: Root
let container: HTMLDivElement
beforeEach(() => {
  vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true)
  flow.setViewport.mockClear()
  container = document.createElement('div')
  document.body.append(container)
  root = createRoot(container)
})
afterEach(async () => {
  await act(async () => root.unmount())
  container.remove()
  vi.unstubAllGlobals()
})

function Harness({ session }: { session: WorkflowSession }) {
  const snapshot = useSyncExternalStore(session.subscribe, session.getSnapshot)
  return createElement(WorkflowCanvas, {
    graph: snapshot.draft.graph!, selectedNodeKeys: snapshot.selectedNodeKeys,
    onChange: (graph) => session.editGraph(graph), onSelect: (keys) => session.selectNodes(keys),
    onAddNode: () => {}, onValidationError: () => {},
    onEditStart: (key: string) => session.beginEditGroup(key), onEditEnd: () => session.endEditGroup(),
  } as WorkflowCanvasProps)
}

describe('画布滚轮位移', () => {
  const viewport = { x: 20, y: 30, zoom: 0.8 }

  it('普通滚轮仅上下移动，不改变缩放', () => {
    expect(canvasWheelViewport(viewport, { deltaX: 0, deltaY: 120, deltaMode: 0, shiftKey: false }, 600))
      .toEqual({ x: 20, y: -90, zoom: 0.8 })
  })

  it('Shift滚轮左右移动，兼容浏览器已映射的横向滚轮', () => {
    expect(canvasWheelViewport(viewport, { deltaX: 0, deltaY: 120, deltaMode: 0, shiftKey: true }, 600))
      .toEqual({ x: -100, y: 30, zoom: 0.8 })
    expect(canvasWheelViewport(viewport, { deltaX: -80, deltaY: 0, deltaMode: 0, shiftKey: true }, 600))
      .toEqual({ x: 100, y: 30, zoom: 0.8 })
  })

  it('按行和按页的滚轮单位归一化', () => {
    expect(canvasWheelViewport(viewport, { deltaX: 0, deltaY: 3, deltaMode: 1, shiftKey: false }, 600).y)
      .toBe(-30)
    expect(canvasWheelViewport(viewport, { deltaX: 0, deltaY: 1, deltaMode: 2, shiftKey: false }, 600).y)
      .toBe(-570)
  })
})

describe('画布真实事件接入', () => {
  it('画布重试回调、禁用标记和新活动记录不被节点缓存保留为旧值', async () => {
    const graph: WorkflowGraph = {
      ...createExampleWorkflow(), id: 'retry_flow', projectId: 'project_1',
    }
    graph.nodes = graph.nodes.map((node) => node.id === 'video_1' ? { ...node, status: 'FAILED' } : node)
    const first = vi.fn()
    const second = vi.fn()
    const props: WorkflowCanvasProps = {
      graph, selectedNodeKeys: [], onChange: vi.fn(), onSelect: vi.fn(),
      onAddNode: vi.fn(), onValidationError: vi.fn(), onRetry: first,
    }
    const node = () => (canvasProps.current.nodes as WorkflowFlowNode[]).find((item) => item.id === 'video_1')!
    await act(async () => root.render(createElement(WorkflowCanvas, props)))
    node().data.onRetry!('video_1')
    expect(first).toHaveBeenCalledExactlyOnceWith('video_1')
    expect(node().data.retryState?.canRetry).toBe(true)
    await act(async () => root.render(createElement(WorkflowCanvas, {
      ...props, onRetry: second, retryDisabled: true,
    })))
    node().data.onRetry!('video_1')
    expect(second).toHaveBeenCalledExactlyOnceWith('video_1')
    expect(node().data.retryDisabled).toBe(true)
    const active: WorkflowExecution = {
      id: 'new_batch', workflowId: graph.id, workflowRevision: graph.revision, requestId: 'new_request',
      status: 'QUEUED', createdAt: '2026-11-28T02:00:00Z', updatedAt: '2026-11-28T02:00:00Z',
      nodeExecutions: [{
        id: 'new_node', nodeKey: 'video_1', type: 'VIDEO', title: '视频一', nodeRevision: 1,
        status: 'QUEUED', taskType: null, taskId: null, result: null, errorMessage: null,
      }],
    }
    await act(async () => root.render(createElement(WorkflowCanvas, {
      ...props, onRetry: second, retryDisabled: false, histories: [active],
    })))
    expect(node().data.retryState?.canRetry).toBe(false)
    expect(node().data.retryState?.reason).toContain('排队或运行')
  })

  it('画布滚轮接入平移，缩略图滚轮不触发主画布平移', async () => {
    const session = new WorkflowSession()
    session.selectGraph({ ...createExampleWorkflow(), id: 'flow_wheel', projectId: 'project_1' })
    const previous = session.getSnapshot().draft.graph!.viewport
    await act(async () => root.render(createElement(Harness, { session })))
    const pane = container.querySelector('.fake-pane')!
    await act(async () => pane.dispatchEvent(new WheelEvent('wheel', {
      bubbles: true, cancelable: true, deltaY: 100,
    })))
    expect(flow.setViewport).toHaveBeenCalledWith({ ...previous, y: previous.y - 100 })
    expect(session.getSnapshot().canUndo).toBe(false)
    expect(canvasProps.current.zoomOnScroll).toBe(false)
    flow.setViewport.mockClear()
    await act(async () => container.querySelector('.react-flow__minimap')!.dispatchEvent(new WheelEvent('wheel', {
      bubbles: true, cancelable: true, deltaY: -100,
    })))
    expect(flow.setViewport).not.toHaveBeenCalled()
  })

  it('拖动多个位置事件只产生一次撤销', async () => {
    const session = new WorkflowSession()
    session.selectGraph({ ...createExampleWorkflow(), id: 'flow_drag', projectId: 'project_1' })
    const original = session.getSnapshot().draft.graph!.nodes[0]
    await act(async () => root.render(createElement(Harness, { session })))
    await act(async () => {
      (canvasProps.current.onNodeDragStart as () => void)()
      const change = canvasProps.current.onNodesChange as (changes: unknown[]) => void
      change([{ type: 'position', id: original.id, position: { x: 100, y: 100 }, dragging: true }])
      change([{ type: 'position', id: original.id, position: { x: 200, y: 200 }, dragging: false }])
      ;(canvasProps.current.onNodeDragStop as () => void)()
    })
    await act(async () => session.undo())
    expect(session.getSnapshot().draft.graph!.nodes[0].position).toEqual(original.position)
    expect(session.getSnapshot().canUndo).toBe(false)
  })

  it('快捷键忽略文本输入、弹窗和Shift+Ctrl+Z', () => {
    const event = new KeyboardEvent('keydown', { key: 'z', ctrlKey: true })
    expect(isWorkflowUndoEvent(event, document.body)).toBe(true)
    expect(isWorkflowUndoEvent(event, document.createElement('textarea'))).toBe(false)
    const dialog = document.createElement('div')
    dialog.setAttribute('role', 'dialog')
    const button = dialog.appendChild(document.createElement('button'))
    expect(isWorkflowUndoEvent(event, button)).toBe(false)
    expect(isWorkflowUndoEvent(new KeyboardEvent('keydown', { key: 'z', ctrlKey: true, shiftKey: true }), null))
      .toBe(false)
  })
})
