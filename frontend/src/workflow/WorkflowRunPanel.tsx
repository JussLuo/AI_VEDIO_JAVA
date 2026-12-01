import { executionPrompt, type ExecutionConfirmation } from './state'
import { useEffect, useRef, useState } from 'react'
import {
  IMAGE_ASPECT_RATIOS,
  IMAGE_OUTPUT_FORMATS,
  IMAGE_RESOLUTIONS,
  IMAGE_PROVIDERS,
  imageProviderLabel,
  NODE_STATUS_LABELS,
  NODE_TYPE_LABELS,
  PORT_LABELS,
  VIDEO_ASPECT_RATIOS,
  VIDEO_MODELS,
  VIDEO_RESOLUTIONS,
  type WorkflowExecution,
  type WorkflowExecutionStep,
  type WorkflowNodeExecution,
  type WorkflowGraph,
  type NodeResultSource,
} from './types'
import WorkflowResultView from './WorkflowResultView'
import WorkflowNodeDetailDialog from './WorkflowNodeDetailDialog'
import { isVideoModel, videoModelLabel, videoParameterOptions, videoResolutionLabel } from '../video-models'
import { isFailedGenerationNode, nodeRetryState } from './retry'
import WorkflowRetryButton from './WorkflowRetryButton'

export interface WorkflowRunPanelProps {
  confirmation: ExecutionConfirmation | null
  histories: WorkflowExecution[]
  collapsed: boolean
  busy: boolean
  canConfirm: boolean
  error?: string
  workflowId?: string | null
  onHistoryChanged?: () => void | Promise<void>
  graph?: WorkflowGraph | null
  onUseResult?: (key: string, source: NodeResultSource) => Promise<void>
  resultSelectionDisabled?: boolean
  onRetry?: (key: string) => void
  retryDisabled?: boolean
  onConfirm: () => void
  onCancel: () => void
  onRepreview: () => void
  onPromptChange?: (nodeKey: string, prompt: string) => void
  onToggle: () => void
}

/** 只展示预览响应中的已知参数，不读取当前画布或把对象转换成文本。 */
function PreviewParameters({ step }: { step: WorkflowExecutionStep }) {
  const parameters = step.parameters
  if (!parameters || typeof parameters !== 'object' || Array.isArray(parameters)) {
    return null
  }
  const rows: [string, string][] = []
  const textFields: [string, string, readonly string[]][] = [
    ['resolution', '分辨率', step.type === 'IMAGE' ? IMAGE_RESOLUTIONS : VIDEO_RESOLUTIONS],
    ['aspectRatio', '画幅比例', step.type === 'IMAGE' ? IMAGE_ASPECT_RATIOS : VIDEO_ASPECT_RATIOS],
    ['outputFormat', '输出格式', IMAGE_OUTPUT_FORMATS],
  ]
  for (const [key, label, allowed] of textFields) {
    const value = parameters[key]
    if (typeof value === 'string' && allowed.includes(value)) {
      rows.push([label, key === 'resolution' && step.type === 'VIDEO' ? videoResolutionLabel(value) : value])
    }
  }
  if (step.type === 'IMAGE') {
    if (typeof parameters.provider === 'string'
      && IMAGE_PROVIDERS.includes(parameters.provider as typeof IMAGE_PROVIDERS[number])) {
      rows.push(['图片服务', imageProviderLabel(parameters.provider)])
    }
    if (typeof parameters.size === 'string' && /^[1-9][0-9]{1,3}x[1-9][0-9]{1,3}$/.test(parameters.size)) {
      rows.push(['实际尺寸', parameters.size.replace('x', ' × ')])
    }
    if (typeof parameters.quality === 'string' && ['low', 'medium', 'high', 'auto'].includes(parameters.quality)) {
      rows.push(['生成质量', parameters.quality])
    }
  } else if (step.type === 'VIDEO') {
    const model = parameters.model
    if (typeof model === 'string' && VIDEO_MODELS.includes(model as typeof VIDEO_MODELS[number])) {
      rows.unshift(['视频模型', videoModelLabel(model)])
    }
    const duration = parameters.durationSeconds
    if (typeof duration === 'number' && Number.isSafeInteger(duration)) {
      rows.push(['时长', `${duration} 秒`])
    }
    const design = parameters.designDurationSeconds
    if (typeof design === 'number' && Number.isSafeInteger(design) && design !== duration) {
      rows.push(['分镜设计时长', `${design} 秒（请核对与生成片段的差异）`])
    }
    const options = isVideoModel(model) ? videoParameterOptions(model) : null
    if (options && !options.supportsAudioControl) {
      rows.push(['音频', '接口未提供开关，原声以结果为准'])
    } else if (typeof parameters.generateAudio === 'boolean') {
      rows.push(['生成音频', parameters.generateAudio ? '开启' : '关闭'])
    }
    if (options && !options.supportsSeed) {
      // 不展示该接口没有的随机种子控制。
    } else if (parameters.seed === undefined || parameters.seed === null) {
      rows.push(['随机种子', '随机'])
    } else if (typeof parameters.seed === 'number' && Number.isSafeInteger(parameters.seed)) {
      rows.push(['随机种子', String(parameters.seed)])
    }
  } else if (step.type === 'RENDER') {
    const { width, height, fps } = parameters
    if (typeof width === 'number' && Number.isSafeInteger(width) && width > 0
      && typeof height === 'number' && Number.isSafeInteger(height) && height > 0) {
      rows.push(['输出尺寸', `${width} × ${height}`])
    }
    if (typeof fps === 'number' && Number.isSafeInteger(fps) && fps > 0) {
      rows.push(['帧率', `${fps} 帧 / 秒`])
    }
  }
  if (rows.length === 0) {
    return null
  }
  return (
    <dl className="wf-preview-parameters" aria-label="已解析生成参数">
      {rows.map(([label, value]) => (
        <div key={label}>
          <dt>{label}</dt>
          <dd>{value}</dd>
        </div>
      ))}
    </dl>
  )
}

/** 长度以当前编辑的全文计算，模型限制优先采用后端本次预览值。 */
function PromptEditor({ step, prompt, busy, onChange }: {
  step: WorkflowExecutionStep
  prompt: string
  busy: boolean
  onChange?: (nodeKey: string, prompt: string) => void
}) {
  const model = step.parameters?.model ?? step.model
  const defaults = step.type === 'VIDEO' && isVideoModel(model) ? videoParameterOptions(model) : null
  const minimum = Number.isSafeInteger(step.promptMinLength) && step.promptMinLength! > 0
    ? step.promptMinLength! : defaults?.minPromptLength ?? 1
  const maximum = Number.isSafeInteger(step.promptMaxLength) && step.promptMaxLength! > 0
    ? step.promptMaxLength! : defaults?.maxPromptLength ?? (step.type === 'IMAGE' ? 12000 : null)
  const length = prompt.length
  let problem = ''
  if (prompt.length === 0) {
    problem = `提示词为空，至少需要 ${minimum} 字符`
  } else if (prompt.trim().length === 0) {
    problem = '提示词仅包含空白，请填写有效全文'
  } else if (maximum !== null && length > maximum) {
    problem = `超出上限 ${length - maximum} 字符，请手动精简完整提示词`
  } else if (length < minimum) {
    problem = `至少需要 ${minimum} 字符，当前还差 ${minimum - length} 字符`
  }
  const fieldId = `wf-execution-prompt-${step.nodeKey}`
  return (
    <div className="wf-prompt-editor">
      <label htmlFor={fieldId}>完整提示词</label>
      <textarea
        id={fieldId}
        aria-label={`${step.title}的完整提示词`}
        aria-describedby={`${fieldId}-length ${fieldId}-help`}
        aria-invalid={Boolean(problem)}
        value={prompt}
        disabled={busy}
        rows={8}
        onChange={(event) => onChange?.(step.nodeKey, event.target.value)}
      />
      <p id={`${fieldId}-length`} className="wf-prompt-length" aria-live="polite">
        {`${length} / ${maximum ?? '待后端校验'} 字符`}
      </p>
      <p id={`${fieldId}-help`} className={problem ? 'wf-prompt-problem' : 'wf-prompt-help'}>
        {problem || '可直接编辑本次执行的完整提示词；修改后请重新校验。'}
      </p>
    </div>
  )
}

function StepPreview({ step, index, prompt, busy, onPromptChange }: {
  step: WorkflowExecutionStep
  index: number
  prompt: string
  busy: boolean
  onPromptChange?: (nodeKey: string, prompt: string) => void
}) {
  const editable = !step.reusable && (step.type === 'IMAGE' || step.type === 'VIDEO')
  return (
    <li className="wf-plan-step">
      <div className="wf-step-heading">
        <span className="wf-step-number">{index + 1}</span>
        <div>
          <strong>{step.title}</strong>
          <small>{NODE_TYPE_LABELS[step.type]}{step.model && ` · ${step.model}`}</small>
        </div>
        <span className={step.blockedReason ? 'wf-stale' : step.reusable ? 'wf-reuse' : 'wf-task-badge'}>
          {step.blockedReason ? '已阻断' : step.reusable ? '复用结果' : '新任务'}
        </span>
      </div>
      <p className="wf-step-summary">{step.summary}</p>
      <PreviewParameters step={step} />
      {editable ? (
        <PromptEditor step={step} prompt={prompt} busy={busy} onChange={onPromptChange} />
      ) : step.prompt && (
        <details className="wf-prompt-detail" open>
          <summary>完整提示词</summary>
          <pre>{step.prompt}</pre>
        </details>
      )}
      {step.inputs.length > 0 && (
        <div className="wf-plan-inputs">
          <strong>输入图片与片段</strong>
          {step.inputs.map((input, inputIndex) => (
            <div className="wf-plan-input" key={`${input.sourceKey}-${input.port}-${inputIndex}`}>
              <div>
                <span>{PORT_LABELS[input.port]}</span>
                <small>{input.sourceKey}</small>
              </div>
              {input.result
                ? <WorkflowResultView result={input.result} title={input.sourceKey} compact />
                : <small className="wf-muted">等待前序结果</small>}
            </div>
          ))}
        </div>
      )}
      {step.blockedReason && <p className="wf-step-blocked">{step.blockedReason}</p>}
    </li>
  )
}

function ExecutionDialog(props: WorkflowRunPanelProps & { confirmation: ExecutionConfirmation }) {
  const { confirmation, busy, canConfirm, error, onConfirm, onCancel, onRepreview } = props
  const dialog = useRef<HTMLElement>(null)
  const preview = confirmation.preview
  const blockedReasons = [...new Set(preview.blockedReasons)]
  for (const step of preview.steps) {
    const reason = step.blockedReason
    if (reason && !blockedReasons.includes(reason) && !blockedReasons.includes(`${step.nodeKey}：${reason}`)) {
      blockedReasons.push(reason)
    }
  }

  useEffect(() => {
    const previous = document.activeElement instanceof HTMLElement ? document.activeElement : null
    dialog.current?.focus()
    return () => previous?.focus()
  }, [])

  return (
    <div className="wf-modal-backdrop">
      <section
        className="wf-execution-dialog"
        role="dialog"
        aria-modal="true"
        aria-labelledby="wf-execution-title"
        tabIndex={-1}
        ref={dialog}
        onKeyDown={(event) => {
          if (event.key === 'Escape' && !busy) {
            event.stopPropagation()
            onCancel()
          }
          if (event.key === 'Tab') {
            const controls = dialog.current?.querySelectorAll<HTMLElement>(
              'button:not(:disabled), textarea:not(:disabled), input:not(:disabled), select:not(:disabled), '
                + 'a[href], summary, [tabindex="0"]',
            )
            if (!controls?.length) {
              event.preventDefault()
              return
            }
            const first = controls[0]
            const last = controls[controls.length - 1]
            if (event.shiftKey && (document.activeElement === first || document.activeElement === dialog.current)) {
              event.preventDefault()
              last.focus()
            } else if (!event.shiftKey && (document.activeElement === last || document.activeElement === dialog.current)) {
              event.preventDefault()
              first.focus()
            }
          }
        }}
      >
        <header className="wf-dialog-heading">
          <div>
            <span className="wf-eyebrow">审查生成计划</span>
            <h2 id="wf-execution-title">{confirmation.retryNodeKey ? '重试前确认' : '执行前确认'}</h2>
          </div>
          <button className="wf-icon-button" aria-label="关闭执行预览" disabled={busy} onClick={onCancel}>×</button>
        </header>
        <div className="wf-plan-meta">
          <span>工作流版本 {preview.revision}</span>
          <span>{confirmation.request.includeDependencies ? '运行到所选节点' : '仅执行所选节点'}</span>
        </div>
        <div className="wf-plan-counts">
          <div>
            <strong>{preview.imageTaskCount}</strong>
            <span>图片任务</span>
          </div>
          <div>
            <strong>{preview.videoTaskCount}</strong>
            <span>视频任务</span>
          </div>
          <div>
            <strong>{preview.renderTaskCount}</strong>
            <span>成片任务</span>
          </div>
          <div>
            <strong>{preview.steps.filter((step) => step.reusable).length}</strong>
            <span>复用结果</span>
          </div>
        </div>
        <div className="wf-plan-scroll">
          {confirmation.retryNodeKey && (
            <p className="wf-task-help">本次重试使用当前节点配置。确认后创建新批次，可用的依赖结果将复用。</p>
          )}
          {error && <div className="wf-notice wf-notice-error" role="alert">{error}</div>}
          {blockedReasons.length > 0 && (
            <div className="wf-plan-blocked" role="alert">
              <strong>当前计划有 {blockedReasons.length} 项阻断</strong>
              <ul>
                {blockedReasons.map((reason) => <li key={reason}>{reason}</li>)}
              </ul>
            </div>
          )}
          {confirmation.promptValidationPending && (
            <p className="wf-plan-pending" role="status">
              {busy ? '正在重新校验提示词，请稍候…' : '提示词已修改，请重新校验后确认执行'}
            </p>
          )}
          {!canConfirm && !confirmation.promptValidationPending && blockedReasons.length === 0 && (
            <p className="wf-plan-blocked">工作流已修改或预览已失效，请重新预览。</p>
          )}
          <ol className="wf-plan-steps">
            {preview.steps.map((step, index) => (
              <StepPreview
                key={step.nodeKey}
                step={step}
                index={index}
                prompt={executionPrompt(confirmation, step)}
                busy={busy}
                onPromptChange={props.onPromptChange}
              />
            ))}
          </ol>
        </div>
        <footer className="wf-dialog-footer">
          <p>确认后创建生成任务；上述参数和提示词用于本次执行。</p>
          <div className="wf-dialog-actions">
            <button className="wf-button" disabled={busy} onClick={onCancel}>取消</button>
            <button className="wf-button" disabled={busy} onClick={onRepreview}>重新校验</button>
            <button
              className="wf-button wf-button-primary"
              disabled={busy || !canConfirm}
              onClick={onConfirm}
            >
              {busy ? confirmation.promptValidationPending ? '校验中…' : '提交中…' : '确认执行'}
            </button>
          </div>
        </footer>
      </section>
    </div>
  )
}

function ExecutionHistory({ execution, first, onOpen, graph, histories, onRetry, retryDisabled }: {
  execution: WorkflowExecution
  first: boolean
  onOpen: (node: WorkflowNodeExecution) => void
  graph?: WorkflowGraph | null
  histories: WorkflowExecution[]
  onRetry?: (key: string) => void
  retryDisabled: boolean
}) {
  const time = new Date(execution.createdAt)
  const createdAt = Number.isNaN(time.getTime()) ? execution.createdAt : time.toLocaleString('zh-CN', { hour12: false })
  return (
    <details className="wf-history-batch" open={first}>
      <summary>
        <span className={`wf-status wf-status-${execution.status.toLowerCase()}`}>{NODE_STATUS_LABELS[execution.status]}</span>
        <strong>{execution.nodeExecutions.length} 个节点</strong>
        <span>工作流版本 {execution.workflowRevision}</span>
        <time dateTime={execution.createdAt}>{createdAt}</time>
      </summary>
      <div className="wf-history-nodes">
        {execution.nodeExecutions.map((node) => {
          const current = graph?.id === execution.workflowId
            ? graph.nodes.find((item) => item.id === node.nodeKey) : undefined
          const state = current && current.type !== node.type
            ? { canRetry: false, reason: '当前节点类型已变化，请重新选择节点' }
            : nodeRetryState(current, histories, execution.workflowId)
          return (
            <article className="wf-history-node" key={node.id}>
              <div className="wf-history-node-heading">
                <button className="wf-history-node-title" onClick={() => onOpen(node)}>{node.title}</button>
                <span className={`wf-status wf-status-${node.status.toLowerCase()}`}>{NODE_STATUS_LABELS[node.status]}</span>
              </div>
              <small>{NODE_TYPE_LABELS[node.type]} · 节点版本 {node.nodeRevision}</small>
              <div className="wf-history-node-actions">
                <button
                  className="wf-history-detail-button"
                  onClick={() => onOpen(node)}
                  aria-label={`查看 ${node.title} 的原任务详情`}
                >
                  查看详情 ↗
                </button>
                {isFailedGenerationNode(node) && (
                  <WorkflowRetryButton
                    nodeKey={node.nodeKey}
                    title={node.title}
                    state={state}
                    disabled={retryDisabled}
                    compact
                    onRetry={onRetry}
                  />
                )}
              </div>
              {node.errorMessage && <p className="wf-history-error">{node.errorMessage}</p>}
              <WorkflowResultView result={node.result} title={node.title} download />
            </article>
          )
        })}
      </div>
    </details>
  )
}

export default function WorkflowRunPanel(props: WorkflowRunPanelProps) {
  const { confirmation, histories, collapsed, onToggle } = props
  const currentWorkflowId = props.workflowId === undefined ? histories[0]?.workflowId ?? null : props.workflowId
  const [selected, setSelected] = useState<{ executionId: string; workflowId: string; node: WorkflowNodeExecution } | null>(null)
  const visibleSelection = selected?.workflowId === currentWorkflowId && !confirmation ? selected : null
  const retryNode = props.onRetry ? (key: string) => {
    setSelected(null)
    props.onRetry?.(key)
  } : undefined
  useEffect(() => {
    setSelected((value) => value && (value.workflowId !== currentWorkflowId || confirmation) ? null : value)
  }, [currentWorkflowId, confirmation])
  const active = histories
    .filter((execution) => execution.status === 'QUEUED' || execution.status === 'RUNNING')
    .length
  return (
    <>
      <section className={`wf-history${collapsed ? ' wf-history-collapsed' : ''}`} aria-label="执行历史">
        <button className="wf-history-heading" onClick={onToggle} aria-expanded={!collapsed}>
          <span className="wf-history-heading-title">
            <span aria-hidden="true">◷</span>
            <strong>执行历史</strong>
            <small>{histories.length} 批次</small>
          </span>
          <span>
            {active > 0 && <span className="wf-running-indicator">{active} 批次进行中</span>}
            <span className="wf-collapse-arrow" aria-hidden="true">{collapsed ? '⌃' : '⌄'}</span>
          </span>
        </button>
        {!collapsed && (
          <div className="wf-history-scroll">
            {histories.length === 0 ? (
              <div className="wf-history-empty">
                <span aria-hidden="true">◷</span>
                <strong>还没有执行记录</strong>
                <p>选中图片、视频或成片节点，审查预览后开始生成。</p>
              </div>
            ) : histories.map((execution, index) => (
              <ExecutionHistory
                key={execution.id}
                execution={execution}
                first={index === 0}
                onOpen={(node) => setSelected({ executionId: execution.id, workflowId: execution.workflowId, node })}
                graph={props.graph}
                histories={histories}
                onRetry={retryNode}
                retryDisabled={props.busy || props.retryDisabled === true || confirmation !== null}
              />
            ))}
          </div>
        )}
      </section>
      {confirmation && <ExecutionDialog {...props} confirmation={confirmation} />}
      {visibleSelection && (
        <WorkflowNodeDetailDialog
          key={`${visibleSelection.executionId}-${visibleSelection.node.id}`}
          {...visibleSelection}
          onClose={() => setSelected(null)}
          onUpdated={props.onHistoryChanged}
          currentNode={props.graph?.nodes.find((item) => item.id === visibleSelection.node.nodeKey)}
          onUseResult={props.onUseResult}
          disabled={props.busy || props.resultSelectionDisabled}
          histories={histories}
          onRetry={retryNode}
          retryDisabled={props.retryDisabled}
        />
      )}
    </>
  )
}
