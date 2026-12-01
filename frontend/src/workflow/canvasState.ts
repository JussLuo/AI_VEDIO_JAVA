import type { NodeChange } from '@xyflow/react'
import type { WorkflowGraph, WorkflowViewport } from './types'
import { deleteGraphItems, moveGraphNodes } from './state'

/** 普通滚轮纵向平移，Shift滚轮横向平移；兼容按行、按页与浏览器横向映射。 */
type CanvasWheelEvent = Pick<WheelEvent, 'deltaX' | 'deltaY' | 'deltaMode' | 'shiftKey'>

export function canvasWheelViewport(viewport: WorkflowViewport, event: CanvasWheelEvent, height: number): WorkflowViewport {
  const unit = event.deltaMode === 1 ? 20 : event.deltaMode === 2 ? height : 1
  const delta = event.shiftKey
    ? Math.abs(event.deltaX) > Math.abs(event.deltaY) ? event.deltaX : event.deltaY
    : event.deltaY
  if (!Number.isFinite(delta) || !Number.isFinite(unit)) {
    return viewport
  }
  return event.shiftKey
    ? { ...viewport, x: viewport.x - delta * unit }
    : { ...viewport, y: viewport.y - delta * unit }
}

/** 画布库的选择和测量属于显示状态；只保存位置与删除操作。 */
export function applyCanvasNodeChanges(graph: WorkflowGraph, changes: NodeChange[]): WorkflowGraph {
  const positions = changes.flatMap((change) => change.type === 'position' && change.position
    ? [{ id: change.id, position: change.position }] : [])
  const removed = changes.flatMap((change) => change.type === 'remove' ? [change.id] : [])
  const moved = moveGraphNodes(graph, positions)
  return removed.length > 0 ? deleteGraphItems(moved, { nodes: removed, edges: [] }) : moved
}

export interface CanvasViewportContext {
  event: unknown
  initialized: boolean
}

/** 用户视口操作可以没有 DOM 事件；初始化与库的受控同步不属于编辑。 */
export function applyCanvasViewportChange(graph: WorkflowGraph, next: WorkflowViewport, context: CanvasViewportContext): WorkflowGraph {
  const event = context.event
  const synchronization = event !== null && typeof event === 'object' && 'sync' in event && event.sync === true
  if (!context.initialized || synchronization || !Number.isFinite(next.x) || !Number.isFinite(next.y)
    || !Number.isFinite(next.zoom) || next.zoom < 0.1 || next.zoom > 4) {
    return graph
  }
  const previous = graph.viewport
  if (Math.abs(previous.x - next.x) < 1e-6 && Math.abs(previous.y - next.y) < 1e-6
    && Math.abs(previous.zoom - next.zoom) < 1e-8) {
    return graph
  }
  return { ...graph, viewport: { ...next } }
}
