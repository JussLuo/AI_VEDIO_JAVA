// @vitest-environment jsdom
import { act, createElement } from 'react'
import { createRoot } from 'react-dom/client'
import { renderToStaticMarkup } from 'react-dom/server'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { getImageModelConfigurations, workflowApi } from './workflow/api'
import { parseWorkflowFile, toGraphInput } from './workflow/graph'
import { createExampleWorkflow } from './workflow/templates'
import { createConfirmation } from './workflow/state'
import WorkflowInspector from './workflow/WorkflowInspector'
import WorkflowNodeDetailDialog from './workflow/WorkflowNodeDetailDialog'
import WorkflowResultHistory from './workflow/WorkflowResultHistory'
import WorkflowRunPanel from './workflow/WorkflowRunPanel'
import type {
  ImageModelConfiguration, WorkflowGraph, WorkflowNodeExecutionDetail, WorkflowResultCandidate,
} from './workflow/types'

const timestamp = '2026-11-29T01:00:00Z'
const relay: ImageModelConfiguration = {
  provider: 'relay', model: 'gpt-image-2', configured: false,
  configurationMessage: '本机中转站图片密钥、模型、服务或代理配置无效',
  quality: 'medium', resolutions: ['1K', '2K', '4K'], aspectRatios: ['16:9', '1:1'],
  outputFormats: ['jpg', 'png'],
  sizes: [{ resolution: '1K', aspectRatio: '16:9', size: '1536x864', blockedReason: null }],
}
const official = { ...relay, provider: 'openai', configured: true, configurationMessage: null }
const replicate = { ...relay, provider: 'replicate', model: 'google/nano-banana-pro', quality: null, sizes: [] }

function graph(): WorkflowGraph {
  return { ...createExampleWorkflow(), id: 'relay_flow', projectId: 'relay_project', revision: 3 }
}

afterEach(() => {
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

function modelSelect(host: HTMLElement): HTMLSelectElement {
  return [...host.querySelectorAll('label')].find((field) => field.querySelector('span')?.textContent === '生成模型')!
    .querySelector('select')!
}

describe('中转站图片模型接入', () => {
  it('三种渠道目录保留中转站未配置状态，读取只调用本机接口', async () => {
    const fetch = vi.fn(async (_input: RequestInfo | URL) => new Response(JSON.stringify([official, replicate, relay])))
    vi.stubGlobal('fetch', fetch)
    expect(await getImageModelConfigurations()).toEqual([official, replicate, relay])
    expect(fetch.mock.calls[0][0]).toBe('/api/image-models')
  })

  it('默认下拉显示中转站，并明确区分原OpenAI渠道', () => {
    const host = document.createElement('div')
    host.innerHTML = renderToStaticMarkup(createElement(WorkflowInspector, {
      graph: graph(), selectedNodeId: 'character_reference', onChange: vi.fn(), onDelete: vi.fn(),
      imageModel: relay, imageModels: [official, replicate, relay],
    }))
    const options = modelSelect(host)
    expect(options.selectedOptions[0].textContent).toContain('跟随默认（GPT-Image-2（中转站））')
    expect([...options.options].find((item) => item.value === 'relay:gpt-image-2')!.textContent).toContain('未配置')
    expect([...options.options].find((item) => item.value === 'openai:gpt-image-2')!.textContent).toContain('OpenAI')
    expect(host.querySelector('.wf-image-model')!.textContent).toContain('中转站图片密钥')
  })

  it.each([
    'gpt-image-2.5-flare', 'gpt-image-2.6-flare', 'gpt-image-2.5-sunburst', 'gpt-image-2.6-sunburst',
  ])('中转别名 %s 在目录、选择与导入中保留原名', async (model) => {
    const alias = { ...relay, model, configured: true, configurationMessage: null }
    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify([official, replicate, alias]))))
    expect((await getImageModelConfigurations())[2].model).toBe(model)
    const value = graph()
    const node = value.nodes.find((item) => item.id === 'character_reference')!
    node.config = { ...node.config, provider: 'relay', model }
    const imported = parseWorkflowFile(JSON.stringify(toGraphInput(value)))
    expect(imported.nodes.find((item) => item.id === node.id)!.config).toMatchObject({ provider: 'relay', model })
    const html = renderToStaticMarkup(createElement(WorkflowInspector, {
      graph: value, selectedNodeId: node.id, onChange: vi.fn(), onDelete: vi.fn(),
      imageModel: alias, imageModels: [official, replicate, alias],
    }))
    expect(html).toContain(model)
    expect(html).not.toContain('不在本机配置目录')
  })

  it('官方节点不接受中转站别名，避免错投其他接口', () => {
    const value = graph()
    value.nodes.find((item) => item.id === 'character_reference')!.config = {
      provider: 'openai', model: 'gpt-image-2.5-flare',
    }
    expect(() => toGraphInput(value)).toThrow()
  })

  it('已有图片节点切到中转站，只修改渠道与模型，参数仍保留', async () => {
    vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true)
    const value = graph()
    value.nodes.find((item) => item.id === 'character_reference')!.config.provider = 'openai'
    value.nodes.find((item) => item.id === 'character_reference')!.config.model = 'gpt-image-2'
    const change = vi.fn()
    const host = document.createElement('div')
    const root = createRoot(host)
    try {
      await act(async () => root.render(createElement(WorkflowInspector, {
        graph: value, selectedNodeId: 'character_reference', onChange: change, onDelete: vi.fn(),
        imageModel: relay, imageModels: [official, replicate, relay],
      })))
      const select = modelSelect(host)
      expect(select.value).toBe('openai:gpt-image-2')
      await act(async () => {
        select.value = 'relay:gpt-image-2'
        select.dispatchEvent(new Event('change', { bubbles: true }))
      })
      expect(change).toHaveBeenCalledExactlyOnceWith('character_reference', {
        config: { provider: 'relay', model: 'gpt-image-2' },
      })
    } finally {
      await act(async () => root.unmount())
    }
  })

  it.each(['gpt-image-2', 'gpt-image-2-2026-04-21'])('导入与导出保留中转站模型 %s', (model) => {
    const value = graph()
    const target = value.nodes.find((item) => item.id === 'character_reference')!
    target.config = { ...target.config, provider: 'relay', model }
    const imported = parseWorkflowFile(JSON.stringify(toGraphInput(value)))
    expect(imported.nodes.find((item) => item.id === target.id)!.config).toMatchObject({ provider: 'relay', model })
  })

  it('执行预览使用冻结的中转站渠道、尺寸与质量', () => {
    const confirmation = createConfirmation({
      graph: graph(), selectionVersion: 1, editVersion: 0, dirty: false, conflict: false, latestGraph: null,
    }, {
      workflowId: 'relay_flow', revision: 3, imageTaskCount: 1, videoTaskCount: 0, renderTaskCount: 0,
      blockedReasons: [], steps: [{
        nodeKey: 'character_reference', title: '图片', type: 'IMAGE', model: 'gpt-image-2',
        summary: '生成图片', reusable: false, blockedReason: null, dependsOn: [], inputs: [], prompt: '完整提示词',
        parameters: { provider: 'relay', size: '1536x864', quality: 'medium', outputFormat: 'png' },
      }],
    }, { nodeKeys: ['character_reference'], includeDependencies: true, requestId: 'confirm_relay' })
    const html = renderToStaticMarkup(createElement(WorkflowRunPanel, {
      confirmation, histories: [], collapsed: false, busy: false, canConfirm: true,
      onConfirm: vi.fn(), onCancel: vi.fn(), onRepreview: vi.fn(), onToggle: vi.fn(),
    }))
    expect(html).toContain('图片服务')
    expect(html).toContain('中转站')
    expect(html).toContain('1536 × 864')
    expect(html).toContain('medium')
  })

  it('中转站待核对详情可正常解析，并展示核对处理入口', async () => {
    vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true)
    const detail: WorkflowNodeExecutionDetail = {
      executionId: 'execution1', workflowId: 'relay_flow', workflowRevision: 3,
      node: {
        id: 'node1', nodeKey: 'character_reference', type: 'IMAGE', nodeRevision: 1, title: '中转站图片',
        status: 'NEEDS_REVIEW', taskType: 'IMAGE', taskId: 'image1', result: null, errorMessage: '请求需核对',
      },
      createdAt: timestamp, updatedAt: timestamp, provider: 'relay', model: 'gpt-image-2', prompt: '原提示词',
      parameters: { size: '1536x864', quality: 'medium' }, result: null, taskMessage: null,
      canCloseReview: true, closureBlockedReason: null,
      task: {
        type: 'IMAGE', id: 'image1', provider: 'relay', model: 'gpt-image-2', status: 'SUBMITTING',
        predictionId: null, createdAt: timestamp, updatedAt: timestamp, errorMessage: '原请求需核对', result: null,
      },
    }
    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify(detail))))
    expect(await workflowApi.getNodeDetail('execution1', 'node1')).toEqual(detail)
    const host = document.createElement('div')
    const root = createRoot(host)
    try {
      await act(async () => root.render(createElement(WorkflowNodeDetailDialog, {
        workflowId: 'relay_flow', executionId: 'execution1', node: detail.node, onClose: vi.fn(),
      })))
      expect(host.textContent).toContain('中转站 图片接口直接返回图片')
      expect(host.textContent).toContain('结束本地待核对记录')
    } finally {
      await act(async () => root.unmount())
    }
  })

  it('相同GPT模型的历史结果展示真实渠道，便于选用中转站成果', async () => {
    vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true)
    const candidate: WorkflowResultCandidate = {
      executionId: 'execution1', nodeExecutionId: 'node1', nodeKey: 'character_reference', nodeRevision: 1,
      title: '原图片', createdAt: timestamp, provider: 'relay', model: 'gpt-image-2', reused: false,
      result: { type: 'IMAGE', id: 'image1', url: '/api/assets/image1/content' },
      selected: false, selectable: true, unavailableReason: null,
    }
    vi.spyOn(workflowApi, 'listNodeResults').mockResolvedValue([candidate, { ...candidate, provider: 'openai' }])
    const host = document.createElement('div')
    const root = createRoot(host)
    try {
      await act(async () => root.render(createElement(WorkflowResultHistory, {
        workflowId: 'relay_flow', node: graph().nodes.find((item) => item.id === 'character_reference')!,
      })))
      await act(async () => host.querySelector<HTMLButtonElement>('button')!.click())
      expect(host.textContent).toContain('GPT-Image-2（中转站）')
      expect(host.textContent).toContain('GPT-Image-2（OpenAI）')
    } finally {
      await act(async () => root.unmount())
    }
  })
})
