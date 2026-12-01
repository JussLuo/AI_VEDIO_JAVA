import { markDescendantsStale } from './graph'
import type { WorkflowEdge, WorkflowGraph, WorkflowNodeInput } from './types'

/** 撤销仅保存创作字段，视口、服务端版本和任务产物始终采用当前值。 */
export interface WorkflowCreativeSnapshot {
  name: string
  nodes: WorkflowNodeInput[]
  edges: WorkflowEdge[]
}

export function creativeSnapshot(graph: WorkflowGraph): WorkflowCreativeSnapshot {
  return structuredClone({
    name: graph.name,
    nodes: graph.nodes.map(({ id, type, title, content, position, config }) => ({
      id, type, title, content, position, config,
    })),
    edges: graph.edges,
  })
}

export function sameCreativeGraph(first: WorkflowGraph, second: WorkflowGraph): boolean {
  return JSON.stringify(creativeSnapshot(first)) === JSON.stringify(creativeSnapshot(second))
}

/** 保留仍存在节点的最新运行态；恢复删除节点时不复活历史任务缓存。 */
export function restoreCreativeGraph(graph: WorkflowGraph, snapshot: WorkflowCreativeSnapshot): WorkflowGraph {
  const currentNodes = new Map(graph.nodes.map((node) => [node.id, node]))
  const affected = new Set<string>()
  const nodes = snapshot.nodes.map((input) => {
    const current = currentNodes.get(input.id)
    const before = current && { type: current.type, title: current.title, content: current.content, config: current.config }
    const after = { type: input.type, title: input.title, content: input.content, config: input.config }
    const previousEdges = graph.edges.filter((edge) => edge.target === input.id)
    const restoredEdges = snapshot.edges.filter((edge) => edge.target === input.id)
    if (JSON.stringify(before) !== JSON.stringify(after)
      || JSON.stringify(previousEdges) !== JSON.stringify(restoredEdges)) {
      affected.add(input.id)
    }
    return {
      ...structuredClone(input),
      revision: current?.revision ?? 1,
      stale: current?.stale ?? true,
      status: current?.status ?? 'DRAFT' as const,
      result: current?.result ?? null,
    }
  })
  return markDescendantsStale({
    ...graph, name: snapshot.name, nodes, edges: structuredClone(snapshot.edges),
  }, [...affected])
}

/** 文本框与弹窗使用自身的快捷键，工作流不抢占原生文字撤销。 */
type UndoKeyEvent = Pick<KeyboardEvent, 'key' | 'ctrlKey' | 'metaKey' | 'altKey' | 'shiftKey' | 'isComposing'>

export function isWorkflowUndoEvent(event: UndoKeyEvent, target: Element | null): boolean {
  return event.key.toLowerCase() === 'z' && (event.ctrlKey || event.metaKey)
    && !event.altKey && !event.shiftKey && !event.isComposing
    && !target?.closest('input, textarea, select, [contenteditable]:not([contenteditable="false"]), [role="dialog"]')
}
