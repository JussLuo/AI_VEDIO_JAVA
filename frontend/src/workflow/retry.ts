import { isGenerationNode } from './state'
import type { WorkflowExecution, WorkflowNode, WorkflowNodeExecution } from './types'

export interface NodeRetryState {
  canRetry: boolean
  reason: string
}

const ACTIVE_STATUSES = new Set(['WAITING', 'QUEUED', 'DISPATCHING', 'RUNNING', 'NEEDS_REVIEW'])

/** 失败记录只提供重试入口，是否可执行仍以当前节点和活动记录为准。 */
export function isFailedGenerationNode(node?: Pick<WorkflowNode, 'type' | 'status'>): boolean {
  return Boolean(node && ['IMAGE', 'VIDEO', 'RENDER'].includes(node.type)
    && (node.status === 'FAILED' || node.status === 'BLOCKED'))
}

/** 配置修正后可重试最近的失败；任何版本的活动记录都要先结束。 */
export function nodeRetryState(
  node: WorkflowNode | undefined,
  histories: WorkflowExecution[],
  workflowId: string,
): NodeRetryState {
  if (!node) {
    return { canRetry: false, reason: '当前节点已删除，请重新选择节点' }
  }
  if (!isGenerationNode(node)) {
    return { canRetry: false, reason: '只有图片、视频和成片节点可以重试' }
  }
  const records: { execution: WorkflowExecution; node: WorkflowNodeExecution }[] = []
  for (const execution of histories) {
    if (execution.workflowId !== workflowId) {
      continue
    }
    for (const record of execution.nodeExecutions) {
      if (record.nodeKey === node.id) {
        records.push({ execution, node: record })
      }
    }
  }
  if (node.status === 'NEEDS_REVIEW' || records.some((record) => record.node.status === 'NEEDS_REVIEW')) {
    return { canRetry: false, reason: '原请求待核对，请先核对费用与结果并结束本地记录' }
  }
  if (ACTIVE_STATUSES.has(node.status) || records.some((record) => ACTIVE_STATUSES.has(record.node.status))) {
    return { canRetry: false, reason: '该节点已有任务排队或运行，请等待任务结束' }
  }
  if (isFailedGenerationNode(node)) {
    return { canRetry: true, reason: '' }
  }
  const latest = records.sort((first, second) =>
    Date.parse(second.execution.createdAt) - Date.parse(first.execution.createdAt))[0]?.node
  if (node.stale && (node.status === 'DRAFT' || node.status === 'READY')
    && latest?.type === node.type && isFailedGenerationNode(latest)) {
    return { canRetry: true, reason: '' }
  }
  return {
    canRetry: false,
    reason: node.status === 'SUCCEEDED' || node.status === 'REUSED'
      ? '当前节点已完成，无需重试' : '当前节点没有可重试的失败记录，请使用执行节点或运行到此',
  }
}
