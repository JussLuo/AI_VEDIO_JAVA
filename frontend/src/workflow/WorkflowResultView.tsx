import { normalizeWorkflowResult } from './graph'
import type { WorkflowResult } from './types'

export interface WorkflowResultViewProps {
  result: WorkflowResult | null
  title: string
  compact?: boolean
  download?: boolean
}

/** 所有媒体和下载链接只使用协议校验后的后端托管内容地址。 */
export default function WorkflowResultView({ result, title, compact = false, download = false }: WorkflowResultViewProps) {
  let safe: WorkflowResult | null
  try {
    safe = normalizeWorkflowResult(result)
  } catch {
    safe = null
  }
  if (!safe) {
    return null
  }
  const label = safe.type === 'IMAGE' ? '图片' : safe.type === 'VIDEO' ? '视频' : '成片'
  const extension = safe.type === 'IMAGE' ? '' : '.mp4'
  return (
    <div className={`wf-result-view${compact ? ' wf-result-compact' : ''}`}>
      {safe.type === 'IMAGE'
        ? <img src={safe.url} alt={`${title}的图片结果`} loading="lazy" draggable={false} />
        : <video src={safe.url} controls={!compact} preload={compact ? 'none' : 'metadata'} aria-label={`${title}的${label}结果`} />}
      {compact && safe.type !== 'IMAGE' && <span className="wf-media-play" aria-hidden="true">▶</span>}
      {download && (
        <a className="wf-download" href={safe.url} download={`${safe.type.toLowerCase()}-${safe.id}${extension}`}>
          ↓ 下载{label}
        </a>
      )}
    </div>
  )
}
