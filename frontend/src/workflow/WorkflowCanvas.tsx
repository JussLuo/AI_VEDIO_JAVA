import { useCallback, useEffect, useRef, useState } from 'react'
import {
  Background,
  BackgroundVariant,
  MarkerType,
  MiniMap,
  Panel,
  ReactFlow,
  applyEdgeChanges,
  applyNodeChanges,
  type Connection,
  type Edge,
  type EdgeChange,
  type NodeChange,
  type OnConnectEnd,
  type ReactFlowInstance,
} from '@xyflow/react'
import '@xyflow/react/dist/style.css'
import { applyCanvasNodeChanges, applyCanvasViewportChange, canvasWheelViewport } from './canvasState'
import { canConnect, connectionValidationError, createEdge, markDescendantsStale } from './graph'
import { deleteGraphItems, updateNodeInGraph } from './state'
import WorkflowNodeCard, { NODE_VISUALS, type WorkflowFlowNode } from './WorkflowNodeCard'
import { nodeRetryState } from './retry'
import type {
  NodeType, WorkflowConnection, WorkflowExecution, WorkflowGraph, WorkflowPosition, WorkflowViewport,
} from './types'

const nodeTypes = { workflow: WorkflowNodeCard }
const EMPTY_HISTORIES: WorkflowExecution[] = []
export const NODE_DRAG_MIME = 'application/x-jingxu-workflow-node'
const portColors: Record<string, string> = { context: '#707d77', image: '#aecf73', video: '#8eb8cf' }
const canvasAriaLabels = {
  'node.a11yDescription.default': '按 Enter 选择节点；方向键移动节点；Delete 删除节点。',
  'node.a11yDescription.keyboardDisabled': '按 Enter 选择节点。',
  'edge.a11yDescription.default': '按 Enter 选择连线；Delete 删除连线。',
}

export interface WorkflowCanvasProps {
  graph: WorkflowGraph
  selectedNodeKeys: string[]
  disabled?: boolean
  onChange: (graph: WorkflowGraph) => void
  onSelect: (keys: string[]) => void
  onAddNode: (type: NodeType, position: WorkflowPosition) => void
  onValidationError: (message: string) => void
  onEditStart?: (key: string) => void
  onEditEnd?: () => void
  onRetry?: (key: string) => void
  retryDisabled?: boolean
  histories?: WorkflowExecution[]
}

interface CanvasRetryOptions {
  onRetry?: (key: string) => void
  disabled: boolean
  histories: WorkflowExecution[]
}

function canvasNodes(
  graph: WorkflowGraph,
  previous: WorkflowFlowNode[],
  selected: string[],
  retry: CanvasRetryOptions,
): WorkflowFlowNode[] {
  const existing = new Map(previous.map((node) => [node.id, node]))
  const nodes = graph.nodes.map((node): WorkflowFlowNode => {
    const current = existing.get(node.id)
    const isSelected = selected.includes(node.id)
    const sameData = current && (current.data.node === node || JSON.stringify(current.data.node) === JSON.stringify(node))
    const retryState = nodeRetryState(node, retry.histories, graph.id)
    const sameRetry = current?.data.onRetry === retry.onRetry && current?.data.retryDisabled === retry.disabled
      && current?.data.retryState?.canRetry === retryState.canRetry
      && current?.data.retryState?.reason === retryState.reason
    if (current && sameData && sameRetry && Boolean(current.selected) === isSelected
      && current.position.x === node.position.x && current.position.y === node.position.y) {
      return current
    }
    return {
      ...current,
      id: node.id,
      type: 'workflow',
      data: { node, onRetry: retry.onRetry, retryState, retryDisabled: retry.disabled },
      position: node.position,
      selected: isSelected,
      ariaLabel: `${node.title}，${node.type === 'IMAGE' ? '图片' : node.type === 'VIDEO' ? '视频' : '创作'}节点`,
    }
  })
  return nodes.length === previous.length && nodes.every((node, index) => node === previous[index]) ? previous : nodes
}

function canvasEdges(graph: WorkflowGraph, previous: Edge[]): Edge[] {
  const existing = new Map(previous.map((edge) => [edge.id, edge]))
  const selected = new Set(previous.filter((edge) => edge.selected).map((edge) => edge.id))
  const edges = graph.edges.map((edge) => {
    const current = existing.get(edge.id)
    if (current && current.source === edge.source && current.target === edge.target
      && current.sourceHandle === edge.sourceHandle && current.targetHandle === edge.targetHandle
      && Boolean(current.selected) === selected.has(edge.id)) {
      return current
    }
    const color = portColors[edge.sourceHandle ?? 'context']
    return {
      ...edge,
      type: 'smoothstep',
      selected: selected.has(edge.id),
      style: { stroke: color, strokeWidth: 1.5 },
      markerEnd: { type: MarkerType.ArrowClosed, width: 16, height: 16, color },
      reconnectable: false,
    }
  })
  return edges.length === previous.length && edges.every((edge, index) => edge === previous[index]) ? previous : edges
}

/** React Flow 保留测量与选择状态，创作输入由上层工作流会话管理。 */
export default function WorkflowCanvas(props: WorkflowCanvasProps) {
  const {
    graph, selectedNodeKeys, disabled = false, onChange, onSelect, onAddNode, onValidationError,
    onEditStart, onEditEnd, onRetry, retryDisabled = false, histories = EMPTY_HISTORIES,
  } = props
  const [nodes, setNodes] = useState(() => canvasNodes(graph, [], selectedNodeKeys, {
    onRetry, disabled: disabled || retryDisabled, histories,
  }))
  const [edges, setEdges] = useState(() => canvasEdges(graph, []))
  const [viewport, setViewport] = useState(graph.viewport)
  const graphRef = useRef(graph)
  const editCallbacks = useRef({ onEditStart, onEditEnd })
  editCallbacks.current = { onEditStart, onEditEnd }
  const canvasElement = useRef<HTMLDivElement>(null)
  const instance = useRef<ReactFlowInstance<WorkflowFlowNode, Edge> | null>(null)
  const active = useRef(true)
  graphRef.current = graph

  useEffect(() => {
    setNodes((previous) => canvasNodes(graph, previous, selectedNodeKeys, {
      onRetry, disabled: disabled || retryDisabled, histories,
    }))
    setEdges((previous) => canvasEdges(graph, previous))
  }, [graph, selectedNodeKeys, onRetry, disabled, retryDisabled, histories])

  useEffect(() => setViewport(graph.viewport), [graph.viewport.x, graph.viewport.y, graph.viewport.zoom])

  useEffect(() => {
    active.current = true
    return () => { active.current = false }
  }, [])

  const changeGraph = useCallback((next: WorkflowGraph) => {
    if (!disabled && next !== graphRef.current) {
      graphRef.current = next
      onChange(next)
    }
  }, [disabled, onChange])

  const beginDrag = useCallback(() => editCallbacks.current.onEditStart?.('drag'), [])
  const endEdit = useCallback(() => editCallbacks.current.onEditEnd?.(), [])
  const beforeDelete = useCallback(async ({ nodes: removedNodes, edges: removedEdges }: {
    nodes: WorkflowFlowNode[]; edges: Edge[]
  }) => {
    if (removedNodes.length > 0 || removedEdges.length > 0) {
      editCallbacks.current.onEditStart?.('delete')
    }
    return true
  }, [])

  useEffect(() => {
    const canvas = canvasElement.current
    if (!canvas) {
      return
    }
    const wheel = (event: WheelEvent) => {
      const target = event.target instanceof Element ? event.target : null
      const flow = instance.current
      if (!flow || !target || target.closest(
        '.react-flow__minimap, .nowheel, input, textarea, select, [contenteditable="true"], .wf-canvas-controls',
      )) {
        return
      }
      event.preventDefault()
      event.stopPropagation()
      const current = flow.getViewport?.() ?? graphRef.current.viewport
      const next = canvasWheelViewport(current, event, canvas.clientHeight)
      void flow.setViewport(next)
      setViewport(next)
      changeGraph(applyCanvasViewportChange(graphRef.current, next, { event, initialized: true }))
    }
    // 原生非被动监听允许拦截画布滚轮；缩略图继续使用库的独立缩放监听。
    canvas.addEventListener('wheel', wheel, { passive: false, capture: true })
    return () => canvas.removeEventListener('wheel', wheel, { capture: true })
  }, [changeGraph])

  const onNodesChange = useCallback((changes: NodeChange<WorkflowFlowNode>[]) => {
    setNodes((previous) => applyNodeChanges(changes, previous))
    if (!disabled) {
      changeGraph(applyCanvasNodeChanges(graphRef.current, changes))
    }
  }, [disabled, changeGraph])

  const onEdgesChange = useCallback((changes: EdgeChange[]) => {
    setEdges((previous) => applyEdgeChanges(changes, previous))
    const removed = changes.flatMap((change) => change.type === 'remove' ? [change.id] : [])
    if (!disabled && removed.length > 0) {
      changeGraph(deleteGraphItems(graphRef.current, { nodes: [], edges: removed }))
    }
  }, [disabled, changeGraph])

  const onSelectionChange = useCallback(({ nodes: selected }: { nodes: WorkflowFlowNode[] }) => {
    onSelect(selected.map((node) => node.id))
  }, [onSelect])

  const isValidConnection = useCallback((connection: Connection | Edge) => {
    return canConnect(graphRef.current, connection as WorkflowConnection)
  }, [])

  const onConnectEnd = useCallback<OnConnectEnd>((_event, connection) => {
    if (connection.isValid === false && connection.fromNode && connection.toNode
      && connection.fromHandle && connection.toHandle) {
      const forward = connection.fromHandle.type === 'source'
      const candidate = {
        source: forward ? connection.fromNode.id : connection.toNode.id,
        target: forward ? connection.toNode.id : connection.fromNode.id,
        sourceHandle: forward ? connection.fromHandle.id : connection.toHandle.id,
        targetHandle: forward ? connection.toHandle.id : connection.fromHandle.id,
      } as WorkflowConnection
      const error = connectionValidationError(graphRef.current, candidate)
      if (error) {
        onValidationError(error)
      }
    }
  }, [onValidationError])

  const onMoveEnd = useCallback((event: unknown, next: WorkflowViewport) => {
    changeGraph(applyCanvasViewportChange(graphRef.current, next, {
      event, initialized: active.current && instance.current !== null,
    }))
  }, [changeGraph])

  const connect = useCallback((connection: Connection) => {
    if (disabled) {
      return
    }
    const current = graphRef.current
    const input = connection as WorkflowConnection
    const error = connectionValidationError(current, input)
    if (error) {
      onValidationError(error)
      return
    }
    const edge = createEdge(current, input)
    const connected = markDescendantsStale({ ...current, edges: [...current.edges, edge] }, [edge.target])
    changeGraph(updateNodeInGraph(connected, edge.target, {}))
  }, [disabled, changeGraph, onValidationError])

  const saveViewport = async (action: 'in' | 'out' | 'fit') => {
    const flow = instance.current
    if (!flow) {
      return
    }
    if (action === 'fit') {
      await flow.fitView({ padding: 0.16, duration: 200, maxZoom: 1 })
    } else if (action === 'in') {
      await flow.zoomIn({ duration: 120 })
    } else {
      await flow.zoomOut({ duration: 120 })
    }
    if (active.current && instance.current === flow) {
      changeGraph(applyCanvasViewportChange(graphRef.current, flow.getViewport(), { event: null, initialized: true }))
    }
  }

  return (
    <div
      ref={canvasElement}
      className="wf-canvas"
      aria-label="节点工作流画布"
      onDragOver={(event) => {
        if (event.dataTransfer.types.includes(NODE_DRAG_MIME) && !disabled) {
          event.preventDefault()
          event.dataTransfer.dropEffect = 'copy'
        }
      }}
      onDrop={(event) => {
        event.preventDefault()
        const type = event.dataTransfer.getData(NODE_DRAG_MIME)
        if (!disabled && Object.hasOwn(NODE_VISUALS, type) && instance.current) {
          onAddNode(type as NodeType, instance.current.screenToFlowPosition({ x: event.clientX, y: event.clientY }))
        }
      }}
    >
      <ReactFlow<WorkflowFlowNode, Edge>
        nodes={nodes}
        edges={edges}
        nodeTypes={nodeTypes}
        onNodesChange={onNodesChange}
        onEdgesChange={onEdgesChange}
        onNodeDragStart={beginDrag}
        onNodeDragStop={endEdit}
        onSelectionDragStart={beginDrag}
        onSelectionDragStop={endEdit}
        onBeforeDelete={beforeDelete}
        onDelete={endEdit}
        onConnect={connect}
        isValidConnection={isValidConnection}
        onConnectEnd={onConnectEnd}
        onInit={(flow) => {
          instance.current = flow
        }}
        onSelectionChange={onSelectionChange}
        onPaneClick={() => onSelect([])}
        viewport={viewport}
        onViewportChange={setViewport}
        onMoveEnd={onMoveEnd}
        nodesDraggable={!disabled}
        nodesConnectable={!disabled}
        deleteKeyCode={disabled ? null : ['Backspace', 'Delete']}
        selectionOnDrag
        panOnDrag={[1, 2]}
        selectionKeyCode="Shift"
        multiSelectionKeyCode={['Meta', 'Control']}
        panActivationKeyCode="Space"
        zoomOnScroll={false}
        zoomOnPinch={false}
        zoomActivationKeyCode={null}
        panOnScroll={false}
        preventScrolling={false}
        minZoom={0.1}
        maxZoom={4}
        connectionRadius={22}
        colorMode="dark"
        ariaLabelConfig={canvasAriaLabels}
      >
        <Background variant={BackgroundVariant.Dots} gap={22} size={1.2} color="#39433c" />
        <MiniMap<WorkflowFlowNode>
          nodeColor={(node) => NODE_VISUALS[node.data.node.type].color}
          maskColor="rgba(12, 16, 14, 0.58)"
          pannable
          zoomable
          ariaLabel="画布小地图"
        />
        <Panel position="bottom-left" className="wf-canvas-controls">
          <button aria-label="缩小画布" onClick={() => void saveViewport('out')}>−</button>
          <span>{Math.round(viewport.zoom * 100)}%</span>
          <button aria-label="放大画布" onClick={() => void saveViewport('in')}>＋</button>
          <i />
          <button className="wf-fit-button" onClick={() => void saveViewport('fit')}>适应画布</button>
        </Panel>
        <Panel position="top-left" className="wf-canvas-hint">
          <span className="wf-live-dot" />
          {graph.nodes.length} 个节点
          <i>·</i>
          {graph.edges.length} 条连接
        </Panel>
        <Panel position="bottom-center" className="wf-canvas-help">
          <kbd>空格</kbd>
          拖动画布
          <span>·</span>
          <kbd>Shift</kbd>
          框选
          <span>·</span>
          滚轮上下
          <span>·</span>
          <kbd>Shift</kbd>＋滚轮左右
          <span>·</span>
          缩略图滚轮缩放
        </Panel>
      </ReactFlow>
    </div>
  )
}
