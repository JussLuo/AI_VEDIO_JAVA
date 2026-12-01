// @vitest-environment jsdom
import { act, createElement, useSyncExternalStore } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { WorkflowSession } from './workflow/session'
import { workflowApi } from './workflow/api'
import { canConfirmExecution } from './workflow/state'
import WorkflowRunPanel from './workflow/WorkflowRunPanel'
import { createExampleWorkflow } from './workflow/templates'
import type { CreateExecutionRequest, WorkflowExecutionPreview } from './workflow/types'

let container: HTMLDivElement
let root: Root

beforeEach(() => {
  vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true)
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
  return createElement(WorkflowRunPanel, {
    confirmation: snapshot.confirmation, histories: snapshot.histories,
    collapsed: false, busy: snapshot.operation !== null, error: snapshot.error,
    canConfirm: snapshot.confirmation !== null && canConfirmExecution(snapshot.draft, snapshot.confirmation),
    onPromptChange: (key, prompt) => session.updateExecutionPrompt(key, prompt),
    onConfirm: () => { void session.confirmExecution() },
    onCancel: () => session.cancelPreview(),
    onRepreview: () => { void session.repreview() },
    onToggle: () => {},
  })
}

function button(label: string): HTMLButtonElement {
  const value = [...container.querySelectorAll('button')].find((item) => item.textContent === label)
  expect(value).toBeDefined()
  return value!
}

describe('执行前确认的全文编辑交互', () => {
  it('直接编辑后禁用确认并显示待校验，重新校验后按界面全文提交', async () => {
    const graph = { ...createExampleWorkflow(), id: 'flow_1', projectId: 'project_1', revision: 1 }
    const created: CreateExecutionRequest[] = []
    let sequence = 0
    const session = new WorkflowSession({
      ...workflowApi,
      getWorkflow: async () => graph,
      previewExecution: async (_id, request) => ({
        workflowId: graph.id, revision: 1, imageTaskCount: 0, videoTaskCount: 1, renderTaskCount: 0,
        blockedReasons: [], steps: [{
          nodeKey: 'video_1', title: '视频一', type: 'VIDEO', model: 'rh-kling2.5-std',
          summary: '生成视频', reusable: false, blockedReason: null, dependsOn: [], inputs: [],
          prompt: request.promptOverrides?.video_1 ?? '原始完整提示词',
          promptMinLength: 1, promptMaxLength: 2000,
        }],
      } satisfies WorkflowExecutionPreview),
      createExecution: async (_id, request) => {
        created.push(request)
        throw new Error('提交网络暂时失败')
      },
    }, () => `confirm_${++sequence}`)
    session.selectGraph(graph)
    session.selectNodes(['video_1'])
    await session.prepareExecution(false)
    await act(async () => root.render(createElement(Harness, { session })))
    const textarea = container.querySelector('textarea')
    expect(textarea).not.toBeNull()
    expect(textarea!.value).toBe('原始完整提示词')
    const prompt = '  编辑后的全文\n第二行  '
    await act(async () => {
      Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value')!.set!.call(textarea, prompt)
      textarea!.dispatchEvent(new Event('input', { bubbles: true }))
    })
    expect(session.getSnapshot().confirmation!.request.promptOverrides).toEqual({ video_1: prompt })
    expect(button('确认执行').disabled).toBe(true)
    expect(container.textContent).toContain('提示词已修改，请重新校验后确认执行')
    expect(container.textContent).toContain(`${prompt.length} / 2000 字符`)
    await act(async () => button('重新校验').click())
    expect(container.querySelector('textarea')!.value).toBe(prompt)
    expect(button('确认执行').disabled).toBe(false)
    await act(async () => button('确认执行').click())
    expect(created).toHaveLength(1)
    expect(created[0].promptOverrides).toEqual({ video_1: prompt })
    expect(container.querySelector('textarea')!.value).toBe(prompt)
    expect(container.textContent).toContain('提交网络暂时失败')
    await act(async () => button('确认执行').click())
    expect(created[1]).toEqual(created[0])
  })

  it('仅有全文编辑框可用时焦点循环包含 textarea', async () => {
    const graph = { ...createExampleWorkflow(), id: 'flow_1', projectId: 'project_1', revision: 1 }
    const session = new WorkflowSession({
      ...workflowApi, getWorkflow: async () => graph,
      previewExecution: async () => ({
        workflowId: graph.id, revision: 1, imageTaskCount: 1, videoTaskCount: 0, renderTaskCount: 0,
        blockedReasons: [], steps: [{
          nodeKey: 'character_reference', title: '人物参考图', type: 'IMAGE', model: 'google/nano-banana-pro',
          summary: '生成图片', reusable: false, blockedReason: null, dependsOn: [], inputs: [], prompt: '完整提示词',
        }],
      }),
    })
    session.selectGraph(graph)
    session.selectNodes(['character_reference'])
    await session.prepareExecution(false)
    await act(async () => root.render(createElement(Harness, { session })))
    const dialog = container.querySelector<HTMLElement>('[role="dialog"]')!
    for (const control of dialog.querySelectorAll('button')) control.disabled = true
    dialog.focus()
    await act(async () => dialog.dispatchEvent(new KeyboardEvent('keydown', { key: 'Tab', bubbles: true })))
    expect(document.activeElement).toBe(container.querySelector('textarea'))
  })
})
