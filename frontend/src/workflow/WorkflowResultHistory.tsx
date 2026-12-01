import { useEffect, useRef, useState } from 'react'
import { workflowApi } from './api'
import type { NodeResultSource, WorkflowNode, WorkflowResultCandidate } from './types'
import { imageModelLabel, isDirectImageProvider, isSupportedImageModel } from './types'
import { isVideoModel, videoModelLabel } from '../video-models'
import WorkflowResultView from './WorkflowResultView'
import './workflow-result-history.css'

interface Props {
  workflowId: string
  node: WorkflowNode
  disabled?: boolean
  onUseResult?: (key: string, source: NodeResultSource) => Promise<void>
}

function sourceLabel(item: WorkflowResultCandidate): string {
  if (item.reused) return '复用历史成果'
  if (item.model && item.provider && isDirectImageProvider(item.provider)
    && isSupportedImageModel(item.provider, item.model)) {
    return imageModelLabel({ provider: item.provider, model: item.model })
  }
  return isVideoModel(item.model) ? videoModelLabel(item.model) : item.model || '历史模型未记录'
}

function sourceTime(value: string | null): string {
  return value ? new Date(value).toLocaleString('zh-CN', { hour12: false, timeZone: 'Asia/Shanghai' }) : '时间未记录'
}

/** 历史只作为待选来源，当前预览由服务器保存的节点结果决定。 */
export default function WorkflowResultHistory({ workflowId, node, disabled, onUseResult }: Props) {
  const [open, setOpen] = useState(false)
  const [refresh, setRefresh] = useState(0)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [limit, setLimit] = useState(6)
  const [using, setUsing] = useState<string | null>(null)
  const [data, setData] = useState<{ scope: string; entries: WorkflowResultCandidate[] }>({ scope: '', entries: [] })
  const alive = useRef(true)
  const busy = useRef(false)
  const scope = `${workflowId}/${node.id}`
  const currentScope = useRef(scope)
  currentScope.current = scope

  useEffect(() => {
    alive.current = true
    return () => {
      alive.current = false
    }
  }, [])

  useEffect(() => {
    setError('')
    setNotice('')
    setLimit(6)
    setUsing(null)
    busy.current = false
  }, [scope])

  useEffect(() => {
    if (!open) return
    let current = true
    const controller = new AbortController()
    setLoading(true)
    void workflowApi.listNodeResults(workflowId, node.id, controller.signal)
      .then((entries) => { if (current) setData({ scope, entries }) })
      .catch((cause: unknown) => {
        if (current) setError(cause instanceof Error ? cause.message : '读取历史结果失败')
      })
      .finally(() => { if (current) setLoading(false) })
    return () => {
      current = false
      controller.abort()
    }
  }, [workflowId, node.id, node.revision, node.result?.id, node.stale, scope, open, refresh])

  async function useResult(item: WorkflowResultCandidate): Promise<void> {
    if (!onUseResult || disabled || loading || busy.current || !item.selectable) return
    const submittedScope = scope
    busy.current = true
    setUsing(item.nodeExecutionId)
    setError('')
    setNotice('')
    try {
      await onUseResult(node.id, { executionId: item.executionId, nodeExecutionId: item.nodeExecutionId })
      if (alive.current && currentScope.current === submittedScope) {
        setNotice('已采用此结果，生成参数保持原样。')
        setRefresh((value) => value + 1)
      }
    } catch (cause) {
      if (alive.current && currentScope.current === submittedScope) {
        setError(cause instanceof Error ? cause.message : '选用历史结果失败')
        setRefresh((value) => value + 1)
      }
    } finally {
      if (alive.current && currentScope.current === submittedScope) {
        busy.current = false
        setUsing(null)
      }
    }
  }

  const entries = data.scope === scope ? data.entries : []
  return (
    <section className="wf-inspector-section wf-result-history" aria-label="历史生成结果">
      <div className="wf-result-history-heading">
        <h3>历史结果</h3>
        <button className="wf-button" aria-expanded={open} onClick={() => setOpen((value) => !value)}>
          {open ? '收起结果' : '选择历史结果'}
        </button>
      </div>
      {open && <>
        <p className="wf-field-help">直接选用已有产物，下一次生成参数保持原样。</p>
        <button className="wf-button" disabled={loading || Boolean(using)} onClick={() => {
          setError('')
          setRefresh((value) => value + 1)
        }}>
          刷新结果列表
        </button>
        {error && <p role="alert" className="wf-notice wf-notice-error">{error}</p>}
        {notice && <p role="status" className="wf-notice wf-notice-success">{notice}</p>}
        {loading && <p role="status">正在读取历史结果…</p>}
        {!loading && entries.length === 0 && !error && <p className="wf-muted">当前节点还没有历史成功结果。</p>}
        <div className="wf-result-history-list">
          {entries.slice(0, limit).map((item) => {
            const selected = item.result !== null && node.result?.type === item.result.type
              && node.result.id === item.result.id && !node.stale && node.status === 'SUCCEEDED'
            return <article key={item.nodeExecutionId} className="wf-result-history-entry">
              <strong>{sourceLabel(item)}</strong>
              <small>{item.provider || '历史素材'} · {sourceTime(item.createdAt)}</small>
              <small>生成时节点版本 {item.nodeRevision ?? '未记录'}</small>
              <WorkflowResultView result={item.result} title={item.title} compact download />
              {item.unavailableReason && <p className="wf-field-help">{item.unavailableReason}</p>}
              {selected ? <span className="wf-result-selected">当前已采用</span> : (
                <button className="wf-button wf-button-primary"
                  disabled={disabled || loading || Boolean(using) || !onUseResult || !item.selectable}
                  onClick={() => void useResult(item)}>
                  {using === item.nodeExecutionId ? '正在采用…' : '使用此结果'}
                </button>
              )}
            </article>
          })}
        </div>
        {entries.length > limit && <button className="wf-button" onClick={() => setLimit((value) => value + 6)}>
          显示更多结果
        </button>}
      </>}
    </section>
  )
}
