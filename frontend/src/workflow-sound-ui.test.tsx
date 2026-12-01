// @vitest-environment jsdom
import { act, createElement } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'

let container: HTMLDivElement
let root: Root
const plan = {
  workflowId: 'flow', workflowRevision: 1, revision: 0,
  voices: [{ key: 'role', name: '林川', voiceId: 'Wise_Woman', speed: 1 }],
  clips: [{ videoNodeKey: 'video', videoTaskId: 'task', shotNumber: 10, durationSeconds: 5,
    lines: [{ key: 'line', roleKey: 'role', text: '我过来。', startSeconds: 1, endSeconds: 3,
      sourceLineKey: null, telephone: false, emotion: 'neutral' }], effectsPrompt: '雨声', effectsVolume: 0.6 }],
  musicPrompt: '', musicVolume: 0.25, issues: ['请核对角色'],
}
const execution = {
  id: 'execution', workflowId: 'flow', status: 'RUNNING', createdAt: '2026-11-30', resultUrl: null,
  errorMessage: null, tasks: [],
}
let client: any
beforeEach(() => {
  sessionStorage.clear()
  vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true)
  container = document.createElement('div')
  document.body.append(container)
  root = createRoot(container)
  client = {
    getPlan: vi.fn(async () => structuredClone(plan)),
    models: vi.fn(async () => ({ configured: true, configurationMessage: '',
      voices: Array.from({ length: 17 }, (_, i) => ({ voiceId: i ? `voice${i}` : 'Wise_Woman', label: `音色${i}` })), models: [] })),
    histories: vi.fn(async () => []),
    saveVoices: vi.fn(async (_id: string, voices: unknown) => voices),
    savePlan: vi.fn(async (_id: string, value: typeof plan) => ({ ...value, revision: value.revision + 1 })),
    preview: vi.fn(async () => ({ workflowId: 'flow', planRevision: 1, clipCount: 1,
      dialogueTaskCount: 1, effectTaskCount: 1, musicTaskCount: 0, reusedTaskCount: 0, blockedReasons: [] })),
    create: vi.fn(async () => execution), getExecution: vi.fn(async () => execution),
    retry: vi.fn(async () => execution),
    retryAll: vi.fn(async () => execution),
  }
})
afterEach(async () => {
  await act(async () => root.unmount())
  container.remove()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})
async function render(dirty = false) {
  const module = await import('./workflow/WorkflowSoundPanel')
  await act(async () => root.render(createElement(module.default, {
    workflowId: 'flow', projectId: 'project', workflowRevision: 1, graphDirty: dirty,
    client, onClose: () => {},
  })))
}
it('待核对项尚未清除时保存和预览均不可用', async () => {
  await render()
  expect(button('保存声音计划').disabled).toBe(true)
  expect(button('保存并预览').disabled).toBe(true)
  expect(client.savePlan).not.toHaveBeenCalled()
})
it('保存失败时完整显示镜头对白定位和实际时长', async () => {
  await render()
  await act(async () => button('已核对并清除待核对项').click())
  const message = '对白时间不合法，共2处：\n镜头2，第1句：0.4至5.6秒，视频实际时长5.04秒\n镜头5，第1句：0.5至6.3秒，视频实际时长5.88秒'
  client.savePlan.mockRejectedValueOnce(new Error(message))
  await act(async () => button('保存声音计划').click())
  expect(container.querySelector('[role="alert"]')?.textContent).toBe(message)
  expect(client.create).not.toHaveBeenCalled()
})
function button(text: string) {
  const item = [...container.querySelectorAll('button')].find(item => item.textContent === text)
  expect(item, text).toBeDefined()
  return item!
}
async function change(label: string, value: string) {
  const input = container.querySelector(`[aria-label="${label}"]`) as HTMLInputElement
  const prototype = input.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype
  await act(async () => {
    Object.getOwnPropertyDescriptor(prototype, 'value')!.set!.call(input, value)
    input.dispatchEvent(new Event('input', { bubbles: true }))
  })
}
it('声音面板保存预览后必须再次明确执行', async () => {
  await render()
  expect(container.querySelector('[aria-label="林川音色"]')!.querySelectorAll('option')).toHaveLength(17)
  await change('line台词', '明天过来。')
  await change('line开始秒', '0.5')
  await act(async () => button('已核对并清除待核对项').click())
  await act(async () => button('保存并预览').click())
  expect(client.create).not.toHaveBeenCalled()
  expect(client.savePlan.mock.calls[0][1].clips[0].lines[0]).toMatchObject({ text: '明天过来。', startSeconds: 0.5 })
  expect(client.preview.mock.calls[0][1].expectedRevision).toBe(1)
  await act(async () => button('一键生成声音并合成').click())
  expect(client.create).toHaveBeenCalledTimes(1)
  expect(client.create.mock.calls[0][1].requestId).toBe(client.preview.mock.calls[0][1].requestId)
})
it('工作流草稿未保存时不读取或生成声音', async () => {
  await render(true)
  expect(container.textContent).toContain('请先保存工作流')
  expect(client.getPlan).not.toHaveBeenCalled()
})
it('成功音频可试听，只有失败任务显示重试', async () => {
  client.histories.mockResolvedValue([{ ...execution, status: 'FAILED', tasks: [
    { id: 'ok', key: 'ok', type: 'DIALOGUE', status: 'SUCCEEDED', resultUrl: '/api/sound-tasks/ok/content', text: '台词', reused: true },
    { id: 'failed', key: 'failed', type: 'EFFECT', status: 'FAILED', errorMessage: '失败', retryable: true },
    { id: 'review', key: 'review', type: 'MUSIC', status: 'NEEDS_REVIEW', errorMessage: '提交待核对' },
  ] }])
  await render()
  expect(container.querySelectorAll('audio')).toHaveLength(1)
  expect(container.textContent).toContain('提交待核对')
  expect([...container.querySelectorAll('button')].filter(item => item.textContent === '重试失败项')).toHaveLength(1)
  await act(async () => button('重试失败项').click())
  expect(client.retry).toHaveBeenCalledWith('execution', 'failed')
})
function retryExecution() {
  return { ...execution, status: 'FAILED', tasks: [
    { id: 'failed1', key: 'failed1', type: 'EFFECT', status: 'FAILED', text: '雨声', retryable: true },
    { id: 'failed2', key: 'failed2', type: 'DIALOGUE', status: 'FAILED', text: '台词', retryable: true },
    { id: 'permanent', key: 'permanent', type: 'MUSIC', status: 'FAILED', text: '配乐', retryable: false },
    { id: 'queued', key: 'queued', type: 'MIX', status: 'QUEUED', text: '', retryable: false },
    { id: 'running', key: 'running', type: 'EFFECT', status: 'RUNNING', text: '', retryable: false },
    { id: 'done', key: 'done', type: 'DIALOGUE', status: 'SUCCEEDED', text: '', retryable: false },
  ] }
}
it('一键重试只统计明确可重试失败项并显示状态数量', async () => {
  client.histories.mockResolvedValue([retryExecution()])
  await render()
  expect(button('一键重试失败项（2）').disabled).toBe(false)
  expect([...container.querySelectorAll('button')].filter(item => item.textContent === '重试失败项')).toHaveLength(2)
  expect(container.textContent).toContain('排队 1')
  expect(container.textContent).toContain('生成 1')
  expect(container.textContent).toContain('成功 1')
  await act(async () => button('一键重试失败项（2）').click())
  expect(client.retryAll).toHaveBeenCalledTimes(1)
  expect(client.retryAll.mock.calls[0][0]).toBe('execution')
  expect(client.retryAll.mock.calls[0][1]).toMatch(/^[A-Za-z0-9_-]{1,80}$/)
  expect(client.create).not.toHaveBeenCalled()
})
it('一键重试提交中连点只发送一个排队请求', async () => {
  client.histories.mockResolvedValue([retryExecution()])
  let resolve!: (value: typeof execution) => void
  client.retryAll.mockImplementationOnce(() => new Promise(value => { resolve = value }))
  await render()
  await act(async () => {
    button('一键重试失败项（2）').click()
    button('一键重试失败项（2）').click()
  })
  expect(client.retryAll).toHaveBeenCalledTimes(1)
  expect(button('确认重试排队结果').disabled).toBe(true)
  await act(async () => resolve(execution))
})
it('一键重试响应丢失后重开面板仍沿用原请求标识', async () => {
  client.histories.mockResolvedValue([retryExecution()])
  client.retryAll.mockRejectedValueOnce(new Error('网络中断'))
  await render()
  await act(async () => button('一键重试失败项（2）').click())
  const requestId = client.retryAll.mock.calls[0][1]
  await act(async () => root.render(null))
  await render()
  await act(async () => button('确认重试排队结果').click())
  expect(client.retryAll.mock.calls[1][1]).toBe(requestId)
})
it('批次存在待核对任务时不能一键重新提交', async () => {
  const value = retryExecution()
  value.tasks.push({ id: 'review', key: 'review', type: 'EFFECT', status: 'NEEDS_REVIEW', text: '', retryable: false })
  client.histories.mockResolvedValue([value])
  await render()
  expect(button('一键重试失败项（2）').disabled).toBe(true)
  expect(container.textContent).toContain('请先处理待核对任务')
  expect(client.retryAll).not.toHaveBeenCalled()
})
it('无法保存新的重试标识时不发送可能失去幂等保护的请求', async () => {
  client.histories.mockResolvedValue([retryExecution()])
  await render()
  vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new Error('存储不可用') })
  await act(async () => button('一键重试失败项（2）').click())
  expect(client.retryAll).not.toHaveBeenCalled()
  expect(container.textContent).toContain('尚未发送重试请求')
})
it('重试响应丢失但任务已经排队时仍可用原请求确认结果', async () => {
  client.histories.mockResolvedValue([retryExecution()])
  client.retryAll.mockRejectedValueOnce(new Error('网络中断'))
  await render()
  await act(async () => button('一键重试失败项（2）').click())
  const requestId = client.retryAll.mock.calls[0][1]
  await act(async () => root.render(null))
  client.histories.mockResolvedValue([{ ...retryExecution(), status: 'RUNNING', tasks: [
    { id: 'queued', key: 'queued', type: 'EFFECT', status: 'QUEUED', text: '', retryable: false },
  ] }])
  await render()
  expect(button('确认重试排队结果').disabled).toBe(false)
  await act(async () => button('确认重试排队结果').click())
  expect(client.retryAll.mock.calls[1][1]).toBe(requestId)
})
it('提交网络中断后再次确认沿用同一个请求标识', async () => {
  await render()
  await act(async () => button('已核对并清除待核对项').click())
  await act(async () => button('保存并预览').click())
  client.create.mockRejectedValueOnce(new Error('网络中断'))
  await act(async () => button('一键生成声音并合成').click())
  await act(async () => button('一键生成声音并合成').click())
  expect(client.create.mock.calls[0][1].requestId).toBe(client.create.mock.calls[1][1].requestId)
})
it('编辑预览后的台词必须重新保存预览，不能提交旧计划', async () => {
  await render()
  await act(async () => button('已核对并清除待核对项').click())
  await act(async () => button('保存并预览').click())
  await change('line台词', '改过的台词')
  expect([...container.querySelectorAll('button')].some(item => item.textContent === '一键生成声音并合成')).toBe(false)
  expect(client.create).not.toHaveBeenCalled()
})
it('活动批次自动轮询，卸载后停止查询', async () => {
  vi.useFakeTimers()
  client.histories.mockResolvedValue([execution])
  await render()
  await act(async () => vi.advanceTimersByTimeAsync(3000))
  expect(client.getExecution).toHaveBeenCalledTimes(1)
  await act(async () => root.render(null))
  await act(async () => vi.advanceTimersByTimeAsync(9000))
  expect(client.getExecution).toHaveBeenCalledTimes(1)
  vi.useRealTimers()
})
it('批次失败后仍轮询已提交的运行中子任务', async () => {
  vi.useFakeTimers()
  const failed = { ...execution, status: 'FAILED', tasks: [
    { id: 'running', key: 'running', type: 'DIALOGUE', status: 'RUNNING', text: '待生成' },
  ] }
  client.histories.mockResolvedValue([failed])
  client.getExecution.mockResolvedValue({ ...failed, tasks: [{ ...failed.tasks[0], status: 'SUCCEEDED' }] })
  await render()
  await act(async () => vi.advanceTimersByTimeAsync(3000))
  expect(client.getExecution).toHaveBeenCalledTimes(1)
  expect(container.textContent).toContain('已完成')
  await act(async () => vi.advanceTimersByTimeAsync(6000))
  expect(client.getExecution).toHaveBeenCalledTimes(1)
  vi.useRealTimers()
})
it('批次保留不可重试失败时仍轮询已排队的重试项', async () => {
  vi.useFakeTimers()
  const failed = { ...execution, status: 'FAILED', tasks: [
    { id: 'permanent', key: 'permanent', type: 'MUSIC', status: 'FAILED', text: '不可重试', retryable: false },
    { id: 'queued', key: 'queued', type: 'DIALOGUE', status: 'QUEUED', text: '等待重试', retryable: false },
  ] }
  client.histories.mockResolvedValue([failed])
  client.getExecution.mockResolvedValue({ ...failed, tasks: [failed.tasks[0], { ...failed.tasks[1], status: 'SUCCEEDED' }] })
  await render()
  await act(async () => vi.advanceTimersByTimeAsync(3000))
  expect(client.getExecution).toHaveBeenCalledTimes(1)
  expect(container.textContent).toContain('等待重试 · 已完成')
  await act(async () => vi.advanceTimersByTimeAsync(6000))
  expect(client.getExecution).toHaveBeenCalledTimes(1)
  vi.useRealTimers()
})
it('未选择镜头时不能保存并预览', async () => {
  await render()
  await act(async () => button('已核对并清除待核对项').click())
  await act(async () => button('清空选择').click())
  expect(button('保存并预览').disabled).toBe(true)
  expect(client.preview).not.toHaveBeenCalled()
})
it('提交响应丢失后重新打开面板仍沿用原确认标识', async () => {
  await render()
  await act(async () => button('已核对并清除待核对项').click())
  await act(async () => button('保存并预览').click())
  client.create.mockRejectedValueOnce(new Error('网络中断'))
  await act(async () => button('一键生成声音并合成').click())
  const first = client.create.mock.calls[0][1].requestId
  await act(async () => root.render(null))
  await render()
  expect(button('保存声音计划').disabled).toBe(true)
  expect(button('清空选择').disabled).toBe(true)
  expect(container.querySelector('fieldset')!.disabled).toBe(true)
  await act(async () => button('一键生成声音并合成').click())
  expect(client.create.mock.calls[1][1].requestId).toBe(first)
})
it('只有用户明确核对未创建后才解除提交锁定', async () => {
  await render()
  await act(async () => button('已核对并清除待核对项').click())
  await act(async () => button('保存并预览').click())
  client.create.mockRejectedValueOnce(new Error('请求被拒绝'))
  await act(async () => button('一键生成声音并合成').click())
  expect(button('清空选择').disabled).toBe(true)
  await act(async () => button('查询声音批次').click())
  expect(button('清空选择').disabled).toBe(true)
  await act(async () => button('已核对未创建，重新编辑').click())
  expect(button('清空选择').disabled).toBe(false)
  expect(sessionStorage.getItem('sound-pending-flow')).toBeNull()
  expect(client.create).toHaveBeenCalledTimes(1)
})
it('切换工作流后忽略旧保存回包且不继续创建预览', async () => {
  await render()
  await act(async () => button('已核对并清除待核对项').click())
  let resolve!: (value: typeof plan) => void
  client.savePlan.mockImplementationOnce(() => new Promise(value => { resolve = value }))
  await act(async () => { button('保存并预览').click() })
  const module = await import('./workflow/WorkflowSoundPanel')
  const nextClient = { ...client, getPlan: async () => ({ ...plan, workflowId: 'other' }) }
  await act(async () => root.render(createElement(module.default, {
    workflowId: 'other', projectId: 'otherProject', workflowRevision: 1,
    graphDirty: false, client: nextClient, onClose: () => {},
  })))
  await act(async () => resolve({ ...plan, revision: 1 }))
  expect(client.preview).not.toHaveBeenCalled()
})
