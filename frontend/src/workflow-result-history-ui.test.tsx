// @vitest-environment jsdom
import { act, createElement } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import WorkflowResultHistory from './workflow/WorkflowResultHistory'
import WorkflowNodeDetailDialog from './workflow/WorkflowNodeDetailDialog'
import { workflowApi } from './workflow/api'
import type { WorkflowNode, WorkflowNodeExecution, WorkflowNodeExecutionDetail, WorkflowResultCandidate } from './workflow/types'

const timestamp = '2026-11-28T08:00:00Z'
const resultA = { type: 'VIDEO' as const, id: 'video_a', url: '/api/video-tasks/video_a/content' }
const resultB = { type: 'VIDEO' as const, id: 'video_b', url: '/api/video-tasks/video_b/content' }
const current: WorkflowNode = {
  id: 'video1', type: 'VIDEO', title: '当前视频', content: '当前动作', position: { x: 0, y: 0 },
  config: { model: 'rh-wan2.2', durationSeconds: 5 }, revision: 3, stale: false, status: 'SUCCEEDED', result: resultB,
}

function candidate(model = 'seedance-2.5', result = resultA): WorkflowResultCandidate {
  return {
    executionId: 'execution1', nodeExecutionId: result.id, nodeKey: 'video1', nodeRevision: 1,
    title: '历史视频', createdAt: timestamp, provider: 'replicate', model, reused: false,
    result, selected: false, selectable: true, unavailableReason: null,
  }
}

const roots: { root: Root; host: HTMLElement }[] = []
beforeEach(() => vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true))
afterEach(async () => {
  for (const { root, host } of roots.splice(0)) {
    await act(async () => root.unmount())
    host.remove()
  }
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

function button(host: HTMLElement, label: string): HTMLButtonElement {
  const item = [...host.querySelectorAll('button')].find((entry) => entry.textContent?.trim() === label)
  expect(item).toBeTruthy()
  return item!
}

async function mount(node = current, use = vi.fn(async () => {})) {
  const host = document.createElement('div')
  document.body.append(host)
  const root = createRoot(host)
  roots.push({ root, host })
  await act(async () => root.render(createElement(WorkflowResultHistory, {
    workflowId: 'flow1', node, onUseResult: use,
  })))
  return { root, host, use }
}

describe('历史结果列表与详情', () => {
  it('显示真实模型与时间，采用只发送旧记录，当前结果标记随节点更新', async () => {
    const list = vi.spyOn(workflowApi, 'listNodeResults').mockResolvedValue([
      candidate(), candidate('rh-wan2.2', resultB),
    ])
    const generate = vi.spyOn(workflowApi, 'createExecution')
    const { root, host, use } = await mount()
    expect(list).not.toHaveBeenCalled()
    await act(async () => button(host, '选择历史结果').click())
    expect(host.textContent).toContain('Seedance 2.5')
    expect(host.textContent).toContain('万相 2.2')
    expect(host.querySelectorAll('.wf-result-selected')).toHaveLength(1)
    await act(async () => button(host, '使用此结果').click())
    expect(use).toHaveBeenCalledWith('video1', { executionId: 'execution1', nodeExecutionId: 'video_a' })
    await act(async () => root.render(createElement(WorkflowResultHistory, {
      workflowId: 'flow1', node: { ...current, result: resultA, revision: 4 }, onUseResult: use,
    })))
    const selected = host.querySelector('.wf-result-selected')!.closest('article')!
    expect(selected.textContent).toContain('Seedance 2.5')
    expect(current.config.model).toBe('rh-wan2.2')
    expect(generate).not.toHaveBeenCalled()
  })

  it('失效成果不能采用，错误说明保留', async () => {
    vi.spyOn(workflowApi, 'listNodeResults').mockResolvedValue([{
      ...candidate(), result: null, selectable: false, unavailableReason: '托管文件已不可用',
    }])
    const { host, use } = await mount()
    await act(async () => button(host, '选择历史结果').click())
    expect(button(host, '使用此结果').disabled).toBe(true)
    expect(host.textContent).toContain('托管文件已不可用')
    await act(async () => button(host, '使用此结果').click())
    expect(use).not.toHaveBeenCalled()
  })

  it('切换节点取消旧查询，迟到响应不显示其他节点的结果', async () => {
    let resolve!: (value: WorkflowResultCandidate[]) => void
    const waiting = new Promise<WorkflowResultCandidate[]>((yes) => { resolve = yes })
    const list = vi.spyOn(workflowApi, 'listNodeResults').mockImplementation(async (_id, key) =>
      key === 'video1' ? waiting : [{ ...candidate('rh-wan2.2', resultB), nodeKey: 'video2' }])
    const { root, host, use } = await mount()
    await act(async () => button(host, '选择历史结果').click())
    await act(async () => root.render(createElement(WorkflowResultHistory, {
      workflowId: 'flow1', node: { ...current, id: 'video2' }, onUseResult: use,
    })))
    expect(list.mock.calls[0][2]!.aborted).toBe(true)
    await act(async () => resolve([candidate()]))
    expect(host.textContent).toContain('万相 2.2')
    expect(host.textContent).not.toContain('Seedance 2.5')
  })

  it('原任务详情也可采用成功结果，失败结果不提供采用入口', async () => {
    const history: WorkflowNodeExecution = {
      id: 'history1', nodeKey: 'video1', type: 'VIDEO', nodeRevision: 1, title: '旧视频',
      status: 'SUCCEEDED', taskType: 'VIDEO', taskId: 'video_a', result: resultA, errorMessage: null,
    }
    const detail: WorkflowNodeExecutionDetail = {
      executionId: 'execution1', workflowId: 'flow1', workflowRevision: 1, node: history,
      createdAt: timestamp, updatedAt: timestamp, provider: 'replicate', model: 'seedance-2.5', prompt: '原提示词',
      parameters: { durationSeconds: 5 }, result: resultA, taskMessage: null, canCloseReview: false,
      closureBlockedReason: '无需结束', task: {
        type: 'VIDEO', id: 'video_a', provider: 'replicate', model: 'seedance-2.5', status: 'SUCCEEDED',
        predictionId: 'original_id', createdAt: timestamp, updatedAt: timestamp, errorMessage: null, result: resultA,
      },
    }
    vi.spyOn(workflowApi, 'getNodeDetail').mockResolvedValue(detail)
    const use = vi.fn(async () => {})
    const host = document.createElement('div')
    document.body.append(host)
    const root = createRoot(host)
    roots.push({ root, host })
    await act(async () => root.render(createElement(WorkflowNodeDetailDialog, {
      workflowId: 'flow1', executionId: 'execution1', node: history, currentNode: current,
      onClose: vi.fn(), onUseResult: use,
    })))
    await act(async () => button(host, '使用此结果').click())
    expect(use).toHaveBeenCalledWith('video1', { executionId: 'execution1', nodeExecutionId: 'history1' })
    expect(host.textContent).toContain('已采用此历史结果')
  })
})
