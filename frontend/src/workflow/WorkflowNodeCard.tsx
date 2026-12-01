import { Handle, Position, type Node, type NodeProps } from '@xyflow/react'
import {
  NODE_STATUS_LABELS,
  NODE_TYPE_LABELS,
  PORT_LABELS,
  type NodeType,
  type SourcePort,
  type TargetPort,
  type WorkflowNode,
} from './types'
import WorkflowResultView from './WorkflowResultView'
import { videoModelLabel, videoResolutionLabel } from '../video-models'
import { isFailedGenerationNode, type NodeRetryState } from './retry'
import WorkflowRetryButton from './WorkflowRetryButton'

export type WorkflowFlowNode = Node<{
  node: WorkflowNode
  onRetry?: (key: string) => void
  retryState?: NodeRetryState
  retryDisabled?: boolean
}, 'workflow'>

export const NODE_VISUALS: Record<NodeType, { glyph: string; color: string; description: string }> = {
  BRIEF: { glyph: '☷', color: '#d9d0ae', description: '明确故事的方向' },
  CHARACTER: { glyph: '♙', color: '#d0b6e8', description: '定义人物和造型' },
  STORY: { glyph: '≋', color: '#bab6e5', description: '串联故事与情节' },
  BACKGROUND: { glyph: '⌂', color: '#b4caa3', description: '设定场景与氛围' },
  ART_STYLE: { glyph: '✦', color: '#ddc08f', description: '统一画面美术' },
  SHOT: { glyph: '▥', color: '#a4c8dc', description: '规划画面与动作' },
  IMAGE: { glyph: '▧', color: '#bcdf78', description: '生成参考图和首帧' },
  VIDEO: { glyph: '▷', color: '#a0c9e5', description: '让分镜画面动起来' },
  RENDER: { glyph: '▶', color: '#b7d8a1', description: '拼接视频为成片' },
}

function ports(type: NodeType): { inputs: TargetPort[]; output: SourcePort | null } {
  if (type === 'IMAGE') {
    return { inputs: ['context', 'referenceImage'], output: 'image' }
  }
  if (type === 'VIDEO') {
    return { inputs: ['context', 'firstFrame', 'lastFrame', 'referenceImage'], output: 'video' }
  }
  return type === 'RENDER' ? { inputs: ['video'], output: null } : { inputs: ['context'], output: 'context' }
}

function nodeSummary(node: WorkflowNode): string {
  if (node.type === 'SHOT') {
    return `镜头 ${node.config.shotNumber ?? '—'} · ${node.config.durationSeconds ?? 5} 秒`
  }
  if (node.type === 'IMAGE') {
    const format = String(node.config.outputFormat ?? 'jpg').toUpperCase()
    return `${node.config.resolution ?? '1K'} · ${node.config.aspectRatio ?? '16:9'} · ${format}`
  }
  if (node.type === 'VIDEO') {
    return `${videoModelLabel(node.config.model)} · ${node.config.durationSeconds ?? 5} 秒 · ${videoResolutionLabel(String(node.config.resolution ?? '720p'))}`
  }
  return node.type === 'RENDER' ? '854 × 480 · 24 帧 / 秒' : `${node.content.length} 字创作资料`
}

export default function WorkflowNodeCard({ data, selected, isConnectable }: NodeProps<WorkflowFlowNode>) {
  const node = data.node
  const visual = NODE_VISUALS[node.type]
  const handles = ports(node.type)
  const generating = node.type === 'IMAGE' || node.type === 'VIDEO' || node.type === 'RENDER'
  return (
    <article className={`wf-node-card wf-node-${node.type.toLowerCase()}${selected ? ' wf-node-selected' : ''}`}>
      <header className="wf-node-kind">
        <span className="wf-node-glyph" style={{ color: visual.color }} aria-hidden="true">{visual.glyph}</span>
        <strong>{NODE_TYPE_LABELS[node.type]}</strong>
        <span className="wf-node-menu" aria-hidden="true">···</span>
      </header>
      <div className="wf-node-body">
        <h3>{node.title || `未命名${NODE_TYPE_LABELS[node.type]}`}</h3>
        {node.result ? (
          <WorkflowResultView result={node.result} title={node.title} compact />
        ) : generating ? (
          <div className="wf-node-placeholder">
            <span aria-hidden="true">{visual.glyph}</span>
            <small>{node.content.trim() ? '等待执行' : '添加提示词开始创作'}</small>
          </div>
        ) : (
          <p className="wf-node-content">
            {node.content || (node.type === 'SHOT' ? String(node.config.visualDescription ?? '') : '点击节点，填写创作内容')}
          </p>
        )}
        <p className="wf-node-summary">{nodeSummary(node)}</p>
      </div>
      <footer className="wf-node-footer">
        <span className={`wf-status wf-status-${node.status.toLowerCase()}`}>{NODE_STATUS_LABELS[node.status]}</span>
        {node.stale && <span className="wf-stale">需更新</span>}
        {(isFailedGenerationNode(node) || data.retryState?.canRetry) && (
          <WorkflowRetryButton
            nodeKey={node.id}
            title={node.title}
            state={data.retryState ?? { canRetry: true, reason: '' }}
            disabled={data.retryDisabled}
            compact
            onRetry={data.onRetry}
          />
        )}
      </footer>
      {handles.inputs.map((port, index) => (
        <div className="wf-card-input-port" style={{ top: 58 + index * 27 }} key={port}>
          <Handle
            type="target"
            id={port}
            position={Position.Left}
            isConnectable={isConnectable}
            className={`wf-handle wf-handle-${port}`}
            aria-label={`${PORT_LABELS[port]}输入`}
          />
          <span>{PORT_LABELS[port]}</span>
        </div>
      ))}
      {handles.output && (
        <div className="wf-card-output-port" style={{ top: 71 }}>
          <Handle
            type="source"
            id={handles.output}
            position={Position.Right}
            isConnectable={isConnectable}
            className={`wf-handle wf-handle-${handles.output}`}
            aria-label={`${PORT_LABELS[handles.output]}输出`}
          />
          <span>{PORT_LABELS[handles.output]}</span>
        </div>
      )}
    </article>
  )
}
