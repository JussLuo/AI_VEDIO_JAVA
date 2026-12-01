import { useEffect, useRef, useState } from 'react'
import { WorkflowApiError, workflowApi } from './api'
import {
  NODE_STATUS_LABELS, NODE_TYPE_LABELS,
  isDirectImageProvider, imageProviderLabel,
  type NodeResultSource, type WorkflowNode, type WorkflowNodeExecution, type WorkflowNodeExecutionDetail,
  type WorkflowExecution,
} from './types'
import { isVideoModel, videoModelLabel, videoParameterOptions, videoResolutionLabel } from '../video-models'
import WorkflowResultView from './WorkflowResultView'
import { isFailedGenerationNode, nodeRetryState } from './retry'
import WorkflowRetryButton from './WorkflowRetryButton'

interface Props {
  executionId: string
  workflowId: string
  node: WorkflowNodeExecution
  onClose: () => void
  onUpdated?: () => void | Promise<void>
  currentNode?: WorkflowNode
  disabled?: boolean
  onUseResult?: (key: string, source: NodeResultSource) => Promise<void>
  onRetry?: (key: string) => void
  retryDisabled?: boolean
  histories?: WorkflowExecution[]
}

const TASK_STATUSES: Record<string, string> = {
  QUEUED: '排队中', SUBMITTING: '提交中', PROCESSING: '生成中', RUNNING: '生成中',
  RENDERING: '合成中', SUCCEEDED: '已完成', FAILED: '失败', CLOSED: '本地已结束',
  CANCELED: '已取消', CANCELLED: '已取消',
}

function timeLabel(value: string): string {
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? '时间不可用'
    : date.toLocaleString('zh-CN', { hour12: false, timeZone: 'Asia/Shanghai' })
}

function providerLabel(value: string | null): string {
  return isDirectImageProvider(value) ? imageProviderLabel(value!) : value === 'runninghub' ? 'RunningHub'
    : value === 'replicate' ? 'Replicate' : value || '历史未记录'
}

function modelLabel(value: string | null): string {
  return isVideoModel(value) ? videoModelLabel(value) : value || '历史未记录'
}

function DetailField({ label, value, code = false }: { label: string; value: string; code?: boolean }) {
  return <div><dt>{label}</dt><dd className={code ? 'wf-detail-code' : undefined}>{value}</dd></div>
}

function Parameters({ detail }: { detail: WorkflowNodeExecutionDetail }) {
  const labels: Record<string, string> = {
    resolution: '分辨率', aspectRatio: '画幅比例', outputFormat: '输出格式', size: '实际尺寸',
    quality: '生成质量', durationSeconds: '生成时长', designDurationSeconds: '分镜设计时长',
    generateAudio: '音频', seed: '随机种子', width: '输出宽度', height: '输出高度', fps: '帧率',
  }
  const video = detail.node.type === 'VIDEO' && isVideoModel(detail.model) ? videoParameterOptions(detail.model) : null
  const rows = Object.entries(detail.parameters).flatMap(([key, value]) => {
    if (!labels[key] || (key === 'seed' && video && !video.supportsSeed)) return []
    let text = typeof value === 'boolean' ? (value ? '开启' : '关闭') : String(value)
    if (key === 'resolution' && detail.node.type === 'VIDEO' && typeof value === 'string') {
      text = videoResolutionLabel(value)
    } else if (key === 'aspectRatio' && value === 'adaptive') {
      text = '自适应'
    } else if (key === 'size') {
      text = text.replace('x', ' × ')
    } else if (key.endsWith('DurationSeconds') || key === 'durationSeconds') {
      text += ' 秒'
    } else if (key === 'fps') {
      text += ' 帧 / 秒'
    } else if (key === 'generateAudio' && video && !video.supportsAudioControl) {
      text = '原声以接口结果为准'
    }
    return [[labels[key], text]]
  })
  if (rows.length === 0) return <p className="wf-muted">这条历史没有可用的生成参数。</p>
  return <dl className="wf-detail-fields">{rows.map(([label, value]) => <DetailField key={label} label={label} value={value} />)}</dl>
}

/** 原任务详情独立于画布，查询可取消；结束操作须再次确认并携带状态时间。 */
export default function WorkflowNodeDetailDialog(props: Props) {
  const { executionId, workflowId, node, onClose, onUpdated, currentNode, disabled, onUseResult } = props
  const dialog = useRef<HTMLElement>(null)
  const alive = useRef(true)
  const requestVersion = useRef(0)
  const [detail, setDetail] = useState<WorkflowNodeExecutionDetail | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [refresh, setRefresh] = useState(0)
  const [confirmClose, setConfirmClose] = useState(false)
  const [resultChecked, setResultChecked] = useState(false)
  const [closing, setClosing] = useState(false)
  const [usingResult, setUsingResult] = useState(false)
  const selectingResult = useRef(false)

  useEffect(() => {
    alive.current = true
    const previous = document.activeElement instanceof HTMLElement ? document.activeElement : null
    dialog.current?.focus()
    return () => {
      alive.current = false
      requestVersion.current++
      if (previous?.isConnected) previous.focus()
    }
  }, [])

  useEffect(() => {
    const controller = new AbortController()
    let current = true
    const version = ++requestVersion.current
    setLoading(true)
    setError('')
    setConfirmClose(false)
    setResultChecked(false)
    void workflowApi.getNodeDetail(executionId, node.id, controller.signal)
      .then((value) => {
        if (value.workflowId !== workflowId) throw new Error('返回记录不属于当前工作流，请重新打开详情')
        if (current && version === requestVersion.current) setDetail(value)
      })
      .catch((cause: unknown) => {
        if (current && version === requestVersion.current) {
          setError(cause instanceof Error ? cause.message : '原任务查询失败，请刷新状态')
        }
      })
      .finally(() => {
        if (current && version === requestVersion.current) setLoading(false)
      })
    return () => {
      current = false
      controller.abort()
    }
  }, [executionId, workflowId, node.id, refresh])

  async function closeReview() {
    if (!detail?.canCloseReview || !detail.task || !resultChecked || closing || loading) return
    const version = ++requestVersion.current
    setClosing(true)
    setError('')
    try {
      const value = await workflowApi.closeNodeReview(executionId, node.id, {
        resultChecked: true, expectedTaskUpdatedAt: detail.task.updatedAt,
      })
      if (!alive.current || version !== requestVersion.current) return
      if (value.workflowId !== workflowId) throw new Error('返回记录不属于当前工作流，请刷新状态')
      setDetail(value)
      setConfirmClose(false)
      setResultChecked(false)
      setNotice('本地待核对记录已结束。重新生成时，请重新预览并确认执行。')
      await onUpdated?.()
    } catch (cause) {
      if (!alive.current || version !== requestVersion.current) return
      const message = cause instanceof Error ? cause.message : '结束记录失败，请刷新状态'
      if (cause instanceof WorkflowApiError && cause.status === 409) {
        setNotice(message)
        setRefresh((value) => value + 1)
        await onUpdated?.()
      } else {
        setError(message)
      }
    } finally {
      if (alive.current) setClosing(false)
    }
  }

  const task = detail?.task
  const canUseResult = Boolean(onUseResult && currentNode && detail?.result
    && currentNode.id === detail.node.nodeKey && currentNode.type === detail.node.type
    && ['IMAGE', 'VIDEO'].includes(currentNode.type)
    && detail.result.type === currentNode.type
    && (task ? task.status === 'SUCCEEDED' && task.result
      : ['SUCCEEDED', 'REUSED'].includes(detail.node.status)))
  const selectedResult = Boolean(detail?.result && currentNode?.result
    && detail.result.type === currentNode.result.type && detail.result.id === currentNode.result.id
    && !currentNode.stale && currentNode.status === 'SUCCEEDED')

  async function useHistoricalResult(): Promise<void> {
    if (!onUseResult || !detail || !canUseResult || disabled || loading || closing || selectingResult.current) return
    selectingResult.current = true
    const version = ++requestVersion.current
    setUsingResult(true)
    setError('')
    try {
      await onUseResult(detail.node.nodeKey, { executionId, nodeExecutionId: node.id })
      if (!alive.current || version !== requestVersion.current) return
      setNotice('已采用此历史结果，生成参数与原任务记录保持原样。')
      await onUpdated?.()
    } catch (cause) {
      if (alive.current && version === requestVersion.current) {
        setError(cause instanceof Error ? cause.message : '选用历史结果失败')
        setRefresh((value) => value + 1)
      }
    } finally {
      selectingResult.current = false
      if (alive.current) setUsingResult(false)
    }
  }

  const diagnostic = task?.errorMessage || (task?.status === 'SUCCEEDED' ? '原任务已完成，可查看下方结果。' : detail?.node.errorMessage)
  const retryState = currentNode && (currentNode.id !== node.nodeKey || currentNode.type !== node.type)
    ? { canRetry: false, reason: '当前节点已删除或类型已变化，请重新选择节点' }
    : nodeRetryState(currentNode, props.histories ?? [], workflowId)
  return (
    <div className="wf-modal-backdrop">
      <section
        ref={dialog}
        className="wf-task-dialog"
        role="dialog"
        aria-modal="true"
        aria-labelledby="wf-task-detail-title"
        tabIndex={-1}
        onKeyDown={(event) => {
          if (event.key === 'Escape' && !closing && !usingResult) {
            event.stopPropagation()
            onClose()
          }
          if (event.key !== 'Tab') return
          const controls = dialog.current?.querySelectorAll<HTMLElement>(
            'button:not(:disabled), a[href], input:not(:disabled), summary, video[controls], [tabindex="0"]',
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
        }}
      >
        <header className="wf-dialog-heading">
          <div><span className="wf-eyebrow">执行历史 · 原任务</span><h2 id="wf-task-detail-title">{node.title}</h2></div>
          <button className="wf-icon-button" aria-label="关闭原任务详情" disabled={closing || usingResult} onClick={onClose}>×</button>
        </header>
        <div className="wf-task-detail-scroll" aria-busy={loading}>
          {error && <p className="wf-notice wf-notice-error" role="alert">{error}</p>}
          {notice && <p className="wf-notice wf-notice-success" role="status">{notice}</p>}
          {loading && <p className="wf-muted" role="status">{detail ? '正在刷新原任务状态…' : '正在读取原任务详情…'}</p>}
          {detail && (
            <>
              <section className="wf-task-detail-section">
                <h3>本次执行</h3>
                <dl className="wf-detail-fields">
                  <DetailField label="历史节点状态" value={NODE_STATUS_LABELS[detail.node.status]} />
                  <DetailField label="工作流 / 节点版本" value={`${detail.workflowRevision} / ${detail.node.nodeRevision}`} />
                  <DetailField label="节点类型" value={NODE_TYPE_LABELS[detail.node.type]} />
                  <DetailField label="生成服务" value={providerLabel(detail.provider)} />
                  <DetailField label="当次执行配置模型" value={modelLabel(detail.model)} />
                  <DetailField label="执行时间（北京时间）" value={timeLabel(detail.createdAt)} />
                  <DetailField label="执行批次编号" value={executionId} code />
                </dl>
              </section>
              <section className="wf-task-detail-section">
                <h3>原任务</h3>
                {task ? (
                  <dl className="wf-detail-fields">
                    <DetailField label="当前状态" value={detail.canCloseReview ? '提交结果待核对' : TASK_STATUSES[task.status] || '状态待核对'} />
                    <DetailField label="本地任务编号" value={task.id} code />
                    <DetailField label="上游任务编号" value={task.predictionId || '未收到上游任务编号'} code={Boolean(task.predictionId)} />
                    <DetailField label="任务创建时间" value={timeLabel(task.createdAt)} />
                    <DetailField label="状态更新时间" value={timeLabel(task.updatedAt)} />
                    {task.model !== detail.model && <DetailField label="原任务模型" value={modelLabel(task.model)} />}
                  </dl>
                ) : <p className="wf-muted">{detail.taskMessage || '原任务记录暂不可用，历史信息仍可查看。'}</p>}
                {task && isDirectImageProvider(task.provider) && !task.predictionId && (
                  <p className="wf-task-help">
                    {imageProviderLabel(task.provider!)} 图片接口直接返回图片，没有可查询的上游任务编号。
                    已有请求编号会显示在诊断信息中。
                  </p>
                )}
                {task?.provider === 'runninghub' && (
                  <p className="wf-task-help">
                    {task.predictionId ? '可使用上游任务编号核对 RunningHub 平台记录。' : '这次未收到平台任务编号，请查看提交错误。'}
                    {' '}<a href="https://www.runninghub.cn/enterprise-api/consumerApi" target="_blank" rel="noreferrer">企业级－共享 API Key</a>
                  </p>
                )}
                {task && detail.taskMessage && <p className="wf-task-help">{detail.taskMessage}</p>}
              </section>
              <section className="wf-task-detail-section">
                <h3>原任务诊断</h3>
                <p className="wf-task-diagnostic">{diagnostic || detail.taskMessage || '原任务当前没有错误信息。'}</p>
                {task?.errorMessage && detail.node.errorMessage && task.errorMessage !== detail.node.errorMessage && (
                  <details className="wf-history-diagnostic">
                    <summary>查看历史节点提示</summary><p>{detail.node.errorMessage}</p>
                  </details>
                )}
              </section>
              {detail.result && (
                <section className="wf-task-detail-section">
                  <h3>已托管结果</h3><WorkflowResultView result={detail.result} title={detail.node.title} download />
                  {selectedResult ? <p className="wf-result-selected">当前已采用</p> : canUseResult && (
                    <button className="wf-button wf-button-primary" disabled={disabled || loading || closing || usingResult}
                      onClick={() => void useHistoricalResult()}>
                      {usingResult ? '正在采用…' : '使用此结果'}
                    </button>
                  )}
                </section>
              )}
              <section className="wf-task-detail-section">
                <h3>当次生成参数</h3><Parameters detail={detail} />
                {detail.prompt && <details className="wf-prompt-detail"><summary>完整提示词</summary><pre>{detail.prompt}</pre></details>}
              </section>
              {detail.canCloseReview && (
                <section className="wf-task-detail-section wf-review-actions">
                  <h3>处理待核对记录</h3>
                  <p>核对原任务的费用与结果后，可以结束本地记录，再重新预览生成。</p>
                  {confirmClose ? (
                    <div className="wf-review-confirm">
                      <p>此操作结束本地占用。再次确认执行会创建新的生成请求。</p>
                      <label><input type="checkbox" checked={resultChecked} disabled={closing} onChange={(event) => setResultChecked(event.target.checked)} />我已核对原任务的费用与结果</label>
                      <div className="wf-dialog-actions">
                        <button className="wf-button" disabled={closing} onClick={() => setConfirmClose(false)}>取消结束</button>
                        <button className="wf-button wf-button-danger" disabled={!resultChecked || closing || loading} onClick={() => void closeReview()}>
                          {closing ? '正在结束…' : '确认结束本地记录'}
                        </button>
                      </div>
                    </div>
                  ) : <button className="wf-button wf-button-danger" disabled={loading} onClick={() => setConfirmClose(true)}>结束本地待核对记录</button>}
                </section>
              )}
              {!detail.canCloseReview && detail.node.status === 'NEEDS_REVIEW' && detail.closureBlockedReason && (
                <p className="wf-task-help">{detail.closureBlockedReason}</p>
              )}
            </>
          )}
        </div>
        <footer className="wf-dialog-footer">
          <p>{detail && isFailedGenerationNode(detail.node)
            ? '重试使用当前节点配置，确认后创建新批次。' : '状态来自本次执行绑定的原任务。'}</p>
          <div className="wf-dialog-actions">
            {detail && isFailedGenerationNode(detail.node) && (
              <WorkflowRetryButton
                nodeKey={detail.node.nodeKey}
                title={detail.node.title}
                state={retryState}
                disabled={disabled || props.retryDisabled || loading || closing || usingResult}
                onRetry={props.onRetry}
              />
            )}
            <button className="wf-button" disabled={loading || closing || usingResult} onClick={() => setRefresh((value) => value + 1)}>刷新状态</button>
            <button className="wf-button" disabled={closing || usingResult} onClick={onClose}>关闭详情</button>
          </div>
        </footer>
      </section>
    </div>
  )
}
