import type { NodeRetryState } from './retry'

interface Props {
  nodeKey: string
  title: string
  state: NodeRetryState
  disabled?: boolean
  compact?: boolean
  onRetry?: (key: string) => void
}

/** 各重试入口共用禁用提示，阻止按钮事件触发画布选择或拖拽。 */
export default function WorkflowRetryButton({ nodeKey, title, state, disabled, compact, onRetry }: Props) {
  if (!onRetry) {
    return null
  }
  return (
    <button
      type="button"
      className={`wf-button wf-retry-button nodrag nopan${compact ? ' wf-retry-compact' : ''}`}
      aria-label={`重试 ${title}`}
      title={state.reason || '按当前节点配置重试，先查看执行预览'}
      disabled={disabled || !state.canRetry}
      onPointerDown={(event) => event.stopPropagation()}
      onKeyDown={(event) => event.stopPropagation()}
      onClick={(event) => {
        event.stopPropagation()
        onRetry(nodeKey)
      }}
    >
      <span aria-hidden="true">↻</span>
      重试
    </button>
  )
}
