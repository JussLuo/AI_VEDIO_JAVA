import { useCallback, useEffect, useRef, useState, type ChangeEvent, type FormEvent } from 'react'
import { api, type Project } from '../api'
import { workflowApi } from './api'
import { createNode, toGraphInput } from './graph'
import { createExampleWorkflow } from './templates'
import {
  canConfirmExecution,
  deleteGraphItems,
  isGenerationNode,
  mergeWorkflowCatalog,
  updateNodeInGraph,
  type NodePatch,
} from './state'
import { NODE_TYPES, NODE_TYPE_LABELS, type NodeType, type WorkflowGraph, type WorkflowPosition } from './types'
import { useWorkflow } from './useWorkflow'
import WorkflowCanvas, { NODE_DRAG_MIME } from './WorkflowCanvas'
import WorkflowInspector from './WorkflowInspector'
import WorkflowRunPanel from './WorkflowRunPanel'
import WorkflowSoundPanel from './WorkflowSoundPanel'
import { NODE_VISUALS } from './WorkflowNodeCard'
import { useVideoModels } from '../use-video-models'
import { isWorkflowUndoEvent } from './history'

const PROJECT_STORAGE = 'jingxu-project-id'
const WORKFLOW_STORAGE = 'jingxu-workflow-id'
const EMPTY_GRAPH: WorkflowGraph = {
  schemaVersion: 1,
  id: '',
  projectId: '',
  name: '空白画布',
  revision: 1,
  updatedAt: null,
  viewport: { x: 0, y: 0, zoom: 1 },
  nodes: [],
  edges: [],
}

type Creation = 'project' | 'workflow'
type Navigation =
  | { kind: 'project' | 'workflow'; id: string }
  | { kind: 'example' }
  | { kind: 'creation'; item: Creation }

function readSelection() {
  if (typeof window === 'undefined') {
    return { projectId: '', workflowId: '' }
  }
  const parameters = new URL(window.location.href).searchParams
  const validId = (value: string | null) => value && /^[A-Za-z0-9_-]{1,80}$/.test(value) ? value : ''
  let projectId = validId(parameters.get('project'))
  let workflowId = validId(parameters.get('workflow'))
  try {
    projectId ||= validId(localStorage.getItem(PROJECT_STORAGE))
    workflowId ||= validId(localStorage.getItem(WORKFLOW_STORAGE))
  } catch {
    // 浏览器禁用存储时仍可通过 URL 恢复工作流。
  }
  return { projectId, workflowId }
}

function rememberSelection(projectId: string, workflowId: string): void {
  if (typeof window === 'undefined') {
    return
  }
  const url = new URL(window.location.href)
  if (projectId) {
    url.searchParams.set('project', projectId)
  } else {
    url.searchParams.delete('project')
  }
  if (workflowId) {
    url.searchParams.set('workflow', workflowId)
  } else {
    url.searchParams.delete('workflow')
  }
  window.history.replaceState(null, '', url)
  try {
    if (projectId) {
      localStorage.setItem(PROJECT_STORAGE, projectId)
    } else {
      localStorage.removeItem(PROJECT_STORAGE)
    }
    if (workflowId) {
      localStorage.setItem(WORKFLOW_STORAGE, workflowId)
    } else {
      localStorage.removeItem(WORKFLOW_STORAGE)
    }
  } catch {
    // 只保存标识；存储不可用不影响创作和服务端保存。
  }
}

function downloadFile(blob: Blob, filename: string): void {
  const url = URL.createObjectURL(blob)
  const anchor = document.createElement('a')
  anchor.href = url
  anchor.download = filename
  document.body.append(anchor)
  anchor.click()
  anchor.remove()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}

function NodeLibrary({ disabled, onAdd }: { disabled: boolean; onAdd: (type: NodeType) => void }) {
  return (
    <div className="wf-node-library">
      <div className="wf-pane-heading">
        <h2>节点库</h2>
        <span>点击或拖入</span>
      </div>
      {['创作资料', '生成节点'].map((category, index) => (
        <section key={category}>
          <h3>{category}</h3>
          <div className="wf-library-items">
            {NODE_TYPES.filter((type) => index === 0
              ? !['IMAGE', 'VIDEO', 'RENDER'].includes(type)
              : ['IMAGE', 'VIDEO', 'RENDER'].includes(type)).map((type) => (
              <button
                key={type}
                className="wf-library-node"
                disabled={disabled}
                draggable={!disabled}
                onClick={() => onAdd(type)}
                onDragStart={(event) => {
                  event.dataTransfer.setData(NODE_DRAG_MIME, type)
                  event.dataTransfer.effectAllowed = 'copy'
                }}
              >
                <span className="wf-library-glyph" style={{ color: NODE_VISUALS[type].color }} aria-hidden="true">{NODE_VISUALS[type].glyph}</span>
                <span>
                  <strong>{NODE_TYPE_LABELS[type]}</strong>
                  <small>{NODE_VISUALS[type].description}</small>
                </span>
                <i aria-hidden="true">＋</i>
              </button>
            ))}
          </div>
        </section>
      ))}
    </div>
  )
}

function EmptyStudio({ hasProject, hasWorkflow, busy, onCreate, onExample }: {
  hasProject: boolean
  hasWorkflow: boolean
  busy: boolean
  onCreate: (kind: Creation) => void
  onExample: () => void
}) {
  return (
    <div className="wf-empty-studio">
      <div className="wf-empty-art" aria-hidden="true">
        <span>☷</span>
        <i />
        <span>▧</span>
        <i />
        <span>▷</span>
      </div>
      <span className="wf-eyebrow">从一个想法，到一段故事</span>
      <h2>{hasWorkflow ? '让创作，从第一个节点开始' : '把灵感串成画面'}</h2>
      <p>
        连接需求、人物与分镜，生成参考图、视频和成片。
        <br />
        每一步的内容与参数，都在画布中清晰可见。
      </p>
      <div className="wf-empty-actions">
        {!hasWorkflow && (
          <button
            className="wf-button wf-button-primary"
            disabled={busy}
            onClick={() => onCreate(hasProject ? 'workflow' : 'project')}
          >
            ＋ {hasProject ? '新建工作流' : '新建项目'}
          </button>
        )}
        <button
          className={hasWorkflow ? 'wf-button wf-button-primary' : 'wf-button'}
          disabled={busy}
          onClick={onExample}
        >
          导入 14 节点示例
          <span aria-hidden="true">↗</span>
        </button>
      </div>
      {hasWorkflow && <small className="wf-empty-tip">也可以从左侧节点库点击或拖入节点</small>}
      <div className="wf-empty-path">
        <span>创作资料</span>
        <i>→</i>
        <span>参考图</span>
        <i>→</i>
        <span>分镜视频</span>
        <i>→</i>
        <span>成片</span>
      </div>
    </div>
  )
}

interface CreationDialogProps {
  kind: Creation
  busy: boolean
  error: string
  onSubmit: (name: string) => void
  onCancel: () => void
}

function CreationDialog({ kind, busy, error, onSubmit, onCancel }: CreationDialogProps) {
  const [name, setName] = useState('')
  const label = kind === 'project' ? '项目' : '工作流'
  const submit = (event: FormEvent) => {
    event.preventDefault()
    if (name.trim()) {
      onSubmit(name.trim())
    }
  }
  return (
    <div className="wf-modal-backdrop">
      <form
        className="wf-small-dialog"
        role="dialog"
        aria-modal="true"
        aria-labelledby="wf-create-title"
        onSubmit={submit}
        onKeyDown={(event) => {
          if (event.key === 'Escape' && !busy) {
            onCancel()
          }
        }}
      >
        <div className="wf-dialog-heading">
          <h2 id="wf-create-title">新建{label}</h2>
          <button
            type="button"
            className="wf-icon-button"
            aria-label="关闭新建窗口"
            disabled={busy}
            onClick={onCancel}
          >
            ×
          </button>
        </div>
        <label className="wf-field">
          <span>{label}名称</span>
          <input
            autoFocus
            required
            maxLength={255}
            placeholder={kind === 'project' ? '例如：雨后送信' : '例如：参考图与两镜短片'}
            value={name}
            disabled={busy}
            onChange={(event) => setName(event.target.value)}
          />
        </label>
        {error && <p className="wf-form-error" role="alert">{error}</p>}
        <div className="wf-dialog-actions">
          <button type="button" className="wf-button" disabled={busy} onClick={onCancel}>取消</button>
          <button type="submit" className="wf-button wf-button-primary" disabled={busy || !name.trim()}>
            {busy ? '创建中…' : `创建${label}`}
          </button>
        </div>
      </form>
    </div>
  )
}

/** 项目目录只保存服务端标识；节点、结果和执行数据由独立会话管理。 */
export default function WorkflowWorkbench() {
  const videoCatalog = useVideoModels()
  const {
    session, snapshot, imageModel, imageModelError, imageModelLoading,
    imageModels, imageModelsError, imageModelsLoading,
  } = useWorkflow()
  const { draft, operation } = snapshot
  const graph = draft.graph
  const [projects, setProjects] = useState<Project[]>([])
  const [projectId, setProjectId] = useState('')
  const [workflows, setWorkflows] = useState<WorkflowGraph[]>([])
  const [catalogLoading, setCatalogLoading] = useState(true)
  const [listLoading, setListLoading] = useState(false)
  const [localBusy, setLocalBusy] = useState(false)
  const [localError, setLocalError] = useState('')
  const [creation, setCreation] = useState<Creation | null>(null)
  const [pendingNavigation, setPendingNavigation] = useState<Navigation | null>(null)
  const [historyCollapsed, setHistoryCollapsed] = useState(true)
  const [soundOpen, setSoundOpen] = useState(false)
  const [connectionError, setConnectionError] = useState('')
  const fileInput = useRef<HTMLInputElement>(null)
  const canvasArea = useRef<HTMLDivElement>(null)
  const workbenchRoot = useRef<HTMLDivElement>(null)
  const mounted = useRef(false)
  const projectRef = useRef(projectId)
  const navigationVersion = useRef(0)
  const actionBusy = useRef(false)
  projectRef.current = projectId

  useEffect(() => {
    mounted.current = true
    return () => {
      mounted.current = false
      navigationVersion.current++
    }
  }, [])

  useEffect(() => {
    let stopped = false
    const restore = async () => {
      const selected = readSelection()
      const results = await Promise.allSettled([
        api.listProjects(),
        selected.workflowId ? workflowApi.getWorkflow(selected.workflowId) : Promise.resolve(null),
      ])
      if (stopped) {
        return
      }
      const [projectResult, workflowResult] = results
      if (projectResult.status === 'fulfilled') {
        const entries = projectResult.value
        setProjects(entries)
        const restored = workflowResult.status === 'fulfilled' ? workflowResult.value : null
        const owner = restored && entries.some((project) => project.id === restored.projectId) ? restored.projectId : ''
        const fallback = entries.some((project) => project.id === selected.projectId)
          ? selected.projectId : entries[0]?.id ?? ''
        setProjectId(owner || fallback)
        if (restored && owner) {
          session.selectGraph(restored)
        }
        if (workflowResult.status === 'rejected') {
          setLocalError('上次的工作流暂时无法读取，请在列表中重新选择')
        }
      } else {
        setLocalError(projectResult.reason instanceof Error ? projectResult.reason.message : '项目列表加载失败')
      }
      setCatalogLoading(false)
    }
    void restore()
    return () => { stopped = true }
  }, [session])

  useEffect(() => {
    if (!projectId) {
      setWorkflows([])
      return
    }
    let stopped = false
    setListLoading(true)
    const load = async () => {
      try {
        const entries = await workflowApi.listWorkflows(projectId)
        if (stopped) {
          return
        }
        setWorkflows(mergeWorkflowCatalog(entries, session.getSnapshot().draft.graph, projectId))
        if (session.getSnapshot().draft.graph?.projectId !== projectId) {
          session.selectGraph(entries[0] ?? null)
        }
      } catch (cause) {
        if (!stopped) {
          setLocalError(cause instanceof Error ? cause.message : '工作流列表加载失败')
        }
      } finally {
        if (!stopped) {
          setListLoading(false)
        }
      }
    }
    void load()
    return () => { stopped = true }
  }, [projectId, session])

  useEffect(() => {
    if (!catalogLoading) {
      rememberSelection(projectId, graph?.projectId === projectId ? graph.id : '')
    }
  }, [catalogLoading, projectId, graph?.id, graph?.projectId])

  useEffect(() => {
    const warn = (event: BeforeUnloadEvent) => {
      if (session.getSnapshot().draft.dirty) {
        event.preventDefault()
        event.returnValue = ''
      }
    }
    window.addEventListener('beforeunload', warn)
    return () => window.removeEventListener('beforeunload', warn)
  }, [session])

  const runLocal = async (action: () => Promise<void>) => {
    if (actionBusy.current) {
      return
    }
    actionBusy.current = true
    setLocalBusy(true)
    setLocalError('')
    const version = ++navigationVersion.current
    try {
      await action()
    } catch (cause) {
      if (mounted.current && version === navigationVersion.current) {
        setLocalError(cause instanceof Error ? cause.message : '操作失败')
      }
    } finally {
      actionBusy.current = false
      if (mounted.current && version === navigationVersion.current) {
        setLocalBusy(false)
      }
    }
  }

  const createItem = async (name: string) => {
    const kind = creation
    await runLocal(async () => {
      if (kind === 'project') {
        const project = await api.createProject(name)
        if (mounted.current) {
          session.selectGraph(null)
          setProjects((entries) => [...entries, project])
          setProjectId(project.id)
          setCreation(null)
        }
      } else if (kind === 'workflow' && projectRef.current) {
        const owner = projectRef.current
        const created = await workflowApi.createWorkflow(owner, name)
        if (mounted.current && projectRef.current === owner) {
          setWorkflows((entries) => [created, ...entries])
          session.selectGraph(created)
          setCreation(null)
        }
      }
    })
  }

  const createExample = async () => {
    await runLocal(async () => {
      let owner = projectRef.current
      if (!owner) {
        const project = await api.createProject('雨后送信示例项目')
        if (!mounted.current) {
          return
        }
        owner = project.id
        setProjects((entries) => [...entries, project])
        projectRef.current = owner
        setProjectId(owner)
      }
      const example = createExampleWorkflow()
      const created = await workflowApi.createWorkflow(owner, example.name)
      if (!mounted.current || projectRef.current !== owner) {
        return
      }
      session.selectGraph(created)
      setWorkflows((entries) => [created, ...entries])
      await session.importText(JSON.stringify(toGraphInput(example)))
    })
  }

  const navigate = async (target: Navigation) => {
    setPendingNavigation(null)
    setConnectionError('')
    if (target.kind === 'project') {
      session.selectGraph(null)
      setProjectId(target.id)
      setWorkflows([])
    } else if (target.kind === 'example') {
      await createExample()
    } else if (target.kind === 'creation') {
      setLocalError('')
      setCreation(target.item)
    } else {
      await runLocal(async () => {
        const owner = projectRef.current
        const fresh = await workflowApi.getWorkflow(target.id)
        if (mounted.current && projectRef.current === owner) {
          session.selectGraph(fresh)
        }
      })
    }
  }

  const requestNavigation = (target: Navigation) => {
    if (session.getSnapshot().draft.dirty) {
      setPendingNavigation(target)
    } else {
      void navigate(target)
    }
  }

  const saveAndNavigate = async () => {
    const target = pendingNavigation
    if (!target) {
      return
    }
    await session.save()
    if (!session.getSnapshot().draft.dirty && !session.getSnapshot().error) {
      await navigate(target)
    }
  }

  const changeGraph = useCallback((next: WorkflowGraph) => {
    session.editGraph(next)
    setConnectionError('')
  }, [session])
  const selectNodes = useCallback((keys: string[]) => session.selectNodes(keys), [session])
  const showConnectionError = useCallback((message: string) => setConnectionError(message), [])
  const retryNode = useCallback((key: string) => {
    session.selectNodes([key])
    void session.retryNode(key)
  }, [session])

  const addNode = useCallback((type: NodeType, point?: WorkflowPosition) => {
    const current = session.getSnapshot().draft.graph
    if (!current) {
      return
    }
    if (current.nodes.length >= 500) {
      setConnectionError('工作流最多保存 500 个节点')
      return
    }
    const area = canvasArea.current?.getBoundingClientRect()
    const offset = (current.nodes.length % 5) * 25
    const position = point ?? {
      x: ((area?.width ?? 700) / 2 - current.viewport.x) / current.viewport.zoom - 120 + offset,
      y: ((area?.height ?? 500) / 2 - current.viewport.y) / current.viewport.zoom - 90 + offset,
    }
    try {
      const node = createNode(type, position, current.nodes)
      session.editGraph({ ...current, nodes: [...current.nodes, node] })
      session.selectNodes([node.id])
      setConnectionError('')
    } catch (error) {
      setConnectionError(error instanceof Error ? error.message : '新增节点失败，请检查节点类型和坐标')
    }
  }, [session])

  const changeNode = useCallback((id: string, patch: NodePatch) => {
    const current = session.getSnapshot().draft.graph
    if (current) {
      session.editGraph(updateNodeInGraph(current, id, patch))
    }
  }, [session])

  const deleteNode = useCallback((id: string) => {
    const current = session.getSnapshot().draft.graph
    if (current) {
      session.editGraph(deleteGraphItems(current, { nodes: [id], edges: [] }))
      session.selectNodes(session.getSnapshot().selectedNodeKeys.filter((key) => key !== id))
    }
  }, [session])

  const importFile = async (event: ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0]
    event.target.value = ''
    if (!file) {
      return
    }
    const before = session.getSnapshot().draft
    await runLocal(async () => {
      if (file.size > 5 * 1024 * 1024) {
        throw new Error('工作流 JSON 文件不能超过 5 MiB')
      }
      const text = await file.text()
      if (mounted.current && session.getSnapshot().draft.selectionVersion === before.selectionVersion) {
        await session.importText(text)
      }
    })
  }

  const exportFile = async (format: 'json' | 'markdown') => {
    const download = await session.exportFile(format)
    if (download && mounted.current) {
      downloadFile(download.blob, download.filename)
    }
  }

  const busy = localBusy || operation !== null
  const catalogBusy = busy || catalogLoading || listLoading
  const retryDisabled = catalogBusy || draft.conflict || snapshot.confirmation !== null
  const locked = localBusy || operation === 'importing' || operation === 'loading' || operation === 'submitting'
  useEffect(() => {
    const keydown = (event: KeyboardEvent) => {
      const root = workbenchRoot.current
      const target = event.target instanceof Element ? event.target : null
      if (root && !root.closest('[hidden]') && !locked && session.getSnapshot().canUndo
        && isWorkflowUndoEvent(event, target)) {
        event.preventDefault()
        event.stopPropagation()
        session.undo()
      }
    }
    // 画布空白处点击后焦点可能落到body，快捷键仍须在可见工作流中生效。
    window.addEventListener('keydown', keydown)
    return () => window.removeEventListener('keydown', keydown)
  }, [locked, session])
  const selectedGeneration = graph?.nodes
    .filter((node) => snapshot.selectedNodeKeys.includes(node.id) && isGenerationNode(node)) ?? []
  const selectedProject = projects.find((project) => project.id === projectId)
  const errors = [...new Set([localError, snapshot.error, connectionError].filter(Boolean))]

  return (
    <div
      className="wf-workbench"
      ref={workbenchRoot}
      onFocusCapture={(event) => {
        if (event.target instanceof HTMLInputElement || event.target instanceof HTMLTextAreaElement) {
          session.beginEditGroup('field')
        }
      }}
      onBlurCapture={(event) => {
        if (event.target instanceof HTMLInputElement || event.target instanceof HTMLTextAreaElement) {
          session.endEditGroup()
        }
      }}
    >
      <aside className="wf-sidebar" aria-label="项目与节点库">
        <section className="wf-projects">
          <div className="wf-pane-heading">
            <h2>项目空间</h2>
            <button
              className="wf-icon-button"
              aria-label="新建项目"
              disabled={catalogBusy}
              onClick={() => requestNavigation({ kind: 'creation', item: 'project' })}
            >
              ＋
            </button>
          </div>
          <label className="wf-project-select">
            <span aria-hidden="true">◈</span>
            <select
              aria-label="当前项目"
              value={projectId}
              disabled={catalogBusy || projects.length === 0}
              onChange={(event) => requestNavigation({ kind: 'project', id: event.target.value })}
            >
              {projects.length === 0 && (
                <option value="">{catalogLoading ? '正在加载项目…' : '尚无项目'}</option>
              )}
              {projects.map((project) => <option value={project.id} key={project.id}>{project.name}</option>)}
            </select>
          </label>
          <div className="wf-workflow-list-heading">
            <span>工作流</span>
            <button
              className="wf-icon-button"
              aria-label="新建工作流"
              disabled={catalogBusy || !projectId}
              onClick={() => requestNavigation({ kind: 'creation', item: 'workflow' })}
            >
              ＋
            </button>
          </div>
          <div className="wf-workflow-list">
            {listLoading && <p className="wf-muted">正在加载工作流…</p>}
            {!listLoading && workflows.length === 0 && <p className="wf-muted">{projectId ? '为这个项目创建一张画布' : '先新建或选择一个项目'}</p>}
            {workflows.map((workflow) => (
              <button
                key={workflow.id}
                className={`wf-workflow-item${graph?.id === workflow.id ? ' wf-workflow-active' : ''}`}
                disabled={catalogBusy}
                onClick={() => requestNavigation({ kind: 'workflow', id: workflow.id })}
              >
                <span aria-hidden="true">⌘</span>
                <strong>{graph?.id === workflow.id ? graph.name : workflow.name}</strong>
                <small>{graph?.id === workflow.id && draft.dirty ? '●' : ''}</small>
              </button>
            ))}
          </div>
        </section>
        <NodeLibrary disabled={!graph || locked} onAdd={(type) => addNode(type)} />
        <button
          className="wf-example-button"
          disabled={catalogBusy}
          onClick={() => requestNavigation({ kind: 'example' })}
        >
          <span aria-hidden="true">✦</span>
          <span>
            体验完整示例
            <small>雨后送信 · 14 个节点</small>
          </span>
          <i aria-hidden="true">↗</i>
        </button>
      </aside>
      <main className="wf-main">
        <header className="wf-workflow-toolbar">
          <div className="wf-workflow-title">
            <small>
              {selectedProject?.name ?? '创作空间'}
              <span>/</span>
              工作流
            </small>
            {graph ? (
              <input
                aria-label="工作流名称"
                maxLength={255}
                value={graph.name}
                disabled={locked}
                onChange={(event) => session.editGraph({ ...graph, name: event.target.value })}
              />
            ) : <h1>节点工作流</h1>}
          </div>
          <div className="wf-toolbar-actions">
            <button className="wf-button" disabled={!graph || busy} onClick={() => setSoundOpen(true)}>声音制作</button>
            {graph && (
              <span className={`wf-save-state${draft.dirty ? ' wf-unsaved' : ''}`}>
                <i />
                {draft.dirty ? '未保存' : `已保存 · v${graph.revision}`}
              </span>
            )}
            <button
              className="wf-button"
              disabled={!snapshot.canUndo || busy || locked}
              title="撤销上一次编辑（Ctrl+Z）"
              onClick={() => session.undo()}
            >
              ↶ 撤销
            </button>
            <button
              className="wf-button"
              disabled={!graph || busy || !draft.dirty || draft.conflict}
              onClick={() => void session.save()}
            >
              {operation === 'saving' ? '保存中…' : '保存'}
            </button>
            <button className="wf-button" disabled={!graph || busy} onClick={() => fileInput.current?.click()}>↑ 导入</button>
            <details className="wf-export-menu">
              <summary
                className={`wf-button${!graph || busy ? ' wf-control-disabled' : ''}`}
                aria-disabled={!graph || busy}
              >
                导出
                <span>⌄</span>
              </summary>
              <div>
                <button disabled={!graph || busy} onClick={() => void exportFile('json')}>工作流 JSON</button>
                <button disabled={!graph || busy} onClick={() => void exportFile('markdown')}>Markdown 文档</button>
              </div>
            </details>
          </div>
        </header>
        <div className="wf-execution-toolbar">
          <div className="wf-execution-selection">
            <span className="wf-live-dot" />
            {selectedGeneration.length > 0 ? `已选 ${selectedGeneration.length} 个生成节点` : '选中生成节点，预览后执行'}
          </div>
          <div>
            <button
              className="wf-button wf-button-subtle"
              disabled={selectedGeneration.length === 0 || busy || draft.conflict}
              onClick={() => void session.prepareExecution(false)}
            >
              执行节点
            </button>
            <button
              className="wf-button wf-button-primary"
              disabled={selectedGeneration.length === 0 || busy || draft.conflict}
              onClick={() => void session.prepareExecution(true)}
            >
              {operation === 'previewing' ? '准备预览…' : '运行到此'}
              <span aria-hidden="true">▶</span>
            </button>
          </div>
        </div>
        {(draft.conflict || errors.length > 0 || snapshot.message || snapshot.syncError) && (
          <div className="wf-notifications" aria-live="polite">
            {draft.conflict && (
              <div className="wf-notice wf-notice-warning">
                <span>服务器已有更新，当前草稿已保留。加载最新版将放弃未保存的修改。</span>
                <button disabled={busy} onClick={() => void session.reloadLatest()}>放弃草稿并加载最新版</button>
              </div>
            )}
            {errors.map((error) => <div className="wf-notice wf-notice-error" role="alert" key={error}>{error}</div>)}
            {snapshot.message && <div className="wf-notice wf-notice-success">{snapshot.message}</div>}
            {snapshot.syncError && <div className="wf-notice wf-notice-warning">{snapshot.syncError}</div>}
          </div>
        )}
        <div className="wf-canvas-area" ref={canvasArea}>
          {graph && (
            <WorkflowCanvas
              key={`${graph.id}-${draft.selectionVersion}`}
              graph={graph}
              selectedNodeKeys={snapshot.selectedNodeKeys}
              disabled={locked}
              onChange={changeGraph}
              onSelect={selectNodes}
              onAddNode={addNode}
              onValidationError={showConnectionError}
              onEditStart={(key) => session.beginEditGroup(key)}
              onEditEnd={() => session.endEditGroup()}
              onRetry={retryNode}
              retryDisabled={retryDisabled}
              histories={snapshot.histories}
            />
          )}
          {(!graph || graph.nodes.length === 0) && (
            <div className="wf-empty-overlay">
              <EmptyStudio
                hasProject={Boolean(projectId)}
                hasWorkflow={Boolean(graph)}
                busy={catalogBusy}
                onCreate={(item) => requestNavigation({ kind: 'creation', item })}
                onExample={() => requestNavigation({ kind: 'example' })}
              />
            </div>
          )}
        </div>
        <WorkflowRunPanel
          confirmation={snapshot.confirmation}
          histories={snapshot.histories}
          workflowId={graph?.id ?? null}
          graph={graph}
          onUseResult={(key, source) => session.selectHistoricalResult(key, source)}
          resultSelectionDisabled={locked}
          onRetry={retryNode}
          retryDisabled={retryDisabled}
          onHistoryChanged={() => session.poll()}
          collapsed={historyCollapsed}
          busy={busy}
          canConfirm={snapshot.confirmation !== null && canConfirmExecution(draft, snapshot.confirmation)}
          error={snapshot.error}
          onConfirm={() => {
            setHistoryCollapsed(false)
            void session.confirmExecution()
          }}
          onCancel={() => session.cancelPreview()}
          onRepreview={() => void session.repreview()}
          onPromptChange={(nodeKey, prompt) => session.updateExecutionPrompt(nodeKey, prompt)}
          onToggle={() => setHistoryCollapsed((value) => !value)}
        />
      </main>
      {soundOpen && graph && <WorkflowSoundPanel
        key={`${graph.id}:${graph.revision}:${draft.dirty}`}
        workflowId={graph.id}
        projectId={graph.projectId}
        workflowRevision={graph.revision}
        graphDirty={draft.dirty}
        onClose={() => setSoundOpen(false)}
      />}
      <WorkflowInspector
        graph={graph ?? EMPTY_GRAPH}
        selectedNodeId={snapshot.selectedNodeKeys.at(-1) ?? null}
        disabled={locked}
        onChange={changeNode}
        onUseResult={(key, source) => session.selectHistoricalResult(key, source)}
        onDelete={deleteNode}
        onRetry={retryNode}
        retryDisabled={retryDisabled}
        histories={snapshot.histories}
        imageModel={imageModel}
        imageModelError={imageModelError}
        imageModelLoading={imageModelLoading}
        imageModels={imageModels}
        imageModelsError={imageModelsError}
        imageModelsLoading={imageModelsLoading}
        videoModels={videoCatalog.models}
        videoModelsError={videoCatalog.error}
        videoModelsLoading={videoCatalog.loading}
      />
      <input
        ref={fileInput}
        type="file"
        accept="application/json,.json"
        hidden
        aria-label="导入工作流 JSON 文件"
        onChange={(event) => void importFile(event)}
      />
      {creation && (
        <CreationDialog
          kind={creation}
          busy={catalogBusy}
          error={localError}
          onSubmit={(name) => void createItem(name)}
          onCancel={() => setCreation(null)}
        />
      )}
      {pendingNavigation && (
        <div className="wf-modal-backdrop">
          <section
            className="wf-small-dialog"
            role="dialog"
            aria-modal="true"
            aria-labelledby="wf-unsaved-title"
            onKeyDown={(event) => {
              if (event.key === 'Escape' && !busy) {
                setPendingNavigation(null)
              }
            }}
          >
            <h2 id="wf-unsaved-title">当前流程尚未保存</h2>
            <p>保存修改后继续，或放弃这份草稿。</p>
            {snapshot.error && <p className="wf-form-error">{snapshot.error}</p>}
            <div className="wf-dialog-actions">
              <button className="wf-button" autoFocus disabled={busy} onClick={() => setPendingNavigation(null)}>取消</button>
              <button className="wf-button" disabled={busy} onClick={() => void navigate(pendingNavigation)}>放弃并继续</button>
              <button className="wf-button wf-button-primary" disabled={busy || draft.conflict} onClick={() => void saveAndNavigate()}>保存并继续</button>
            </div>
          </section>
        </div>
      )}
    </div>
  )
}
