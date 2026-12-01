// @vitest-environment jsdom
import { act, createElement, useSyncExternalStore } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api } from './api'
import { WorkflowSession } from './workflow/session'
import { createExampleWorkflow } from './workflow/templates'
import WorkflowWorkbench from './workflow/WorkflowWorkbench'

const fixture = vi.hoisted(() => ({ session: null as WorkflowSession | null }))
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
  default: () => createElement('div', { className: 'test-canvas' }),
  NODE_DRAG_MIME: 'application/x-jingxu-workflow-node',
}))

let root: Root
let container: HTMLDivElement
beforeEach(async () => {
  vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true)
  vi.spyOn(api, 'listProjects').mockResolvedValue([])
  localStorage.clear()
  fixture.session = new WorkflowSession()
  fixture.session.selectGraph({ ...createExampleWorkflow(), id: 'toolbar_flow', projectId: 'toolbar_project' })
  container = document.createElement('div')
  document.body.append(container)
  root = createRoot(container)
  await act(async () => root.render(createElement(WorkflowWorkbench)))
})
afterEach(async () => {
  await act(async () => root.unmount())
  container.remove()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

function undoButton(): HTMLButtonElement {
  return [...container.querySelectorAll('button')].find((button) => button.title.includes('Ctrl+Z'))!
}

async function rename() {
  const session = fixture.session!
  await act(async () => session.editGraph({ ...session.getSnapshot().draft.graph!, name: '测试改名' }))
}

describe('工作流撤销工具栏与全页快捷键', () => {
  it('撤销按钮随记录启用，点击后恢复名称', async () => {
    const original = fixture.session!.getSnapshot().draft.graph!.name
    expect(undoButton().disabled).toBe(true)
    await rename()
    expect(undoButton().disabled).toBe(false)
    await act(async () => undoButton().click())
    expect(fixture.session!.getSnapshot().draft.graph!.name).toBe(original)
    expect(undoButton().disabled).toBe(true)
  })

  it('焦点落在页面正文时Ctrl+Z仍可撤销', async () => {
    const original = fixture.session!.getSnapshot().draft.graph!.name
    await rename()
    const event = new KeyboardEvent('keydown', { key: 'z', ctrlKey: true, bubbles: true, cancelable: true })
    await act(async () => document.body.dispatchEvent(event))
    expect(event.defaultPrevented).toBe(true)
    expect(fixture.session!.getSnapshot().draft.graph!.name).toBe(original)
  })

  it('文本框和隐藏工作流不抢占快捷键', async () => {
    await rename()
    const input = container.querySelector('input[aria-label="工作流名称"]')!
    const inputEvent = new KeyboardEvent('keydown', { key: 'z', ctrlKey: true, bubbles: true, cancelable: true })
    await act(async () => input.dispatchEvent(inputEvent))
    expect(inputEvent.defaultPrevented).toBe(false)
    expect(fixture.session!.getSnapshot().draft.graph!.name).toBe('测试改名')
    container.hidden = true
    const hiddenEvent = new KeyboardEvent('keydown', { key: 'z', ctrlKey: true, bubbles: true, cancelable: true })
    await act(async () => document.body.dispatchEvent(hiddenEvent))
    expect(hiddenEvent.defaultPrevented).toBe(false)
    expect(fixture.session!.getSnapshot().draft.graph!.name).toBe('测试改名')
  })
})
