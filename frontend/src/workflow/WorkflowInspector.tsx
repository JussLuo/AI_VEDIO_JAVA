import {
  IMAGE_ASPECT_RATIOS,
  IMAGE_OUTPUT_FORMATS,
  IMAGE_RESOLUTIONS,
  NODE_STATUS_LABELS,
  NODE_TYPE_LABELS,
  PORT_LABELS,
  videoParameterOptions,
  imageModelLabel,
  type WorkflowGraph,
  type WorkflowNode,
  type ImageModelConfiguration,
  type NodeResultSource,
} from './types'
import type { NodePatch } from './state'
import WorkflowResultView from './WorkflowResultView'
import WorkflowResultHistory from './WorkflowResultHistory'
import { isFailedGenerationNode, nodeRetryState } from './retry'
import WorkflowRetryButton from './WorkflowRetryButton'
import type { WorkflowExecution } from './types'
import {
  VIDEO_MODELS, videoModelLabel, videoModelOrDefault, videoResolutionLabel, type VideoModelConfiguration,
} from '../video-models'

export interface WorkflowInspectorProps {
  graph: WorkflowGraph
  selectedNodeId: string | null
  onChange: (id: string, patch: NodePatch) => void
  onDelete: (id: string) => void
  disabled?: boolean
  imageModel?: ImageModelConfiguration | null
  imageModelError?: string | null
  imageModelLoading?: boolean
  imageModels?: ImageModelConfiguration[] | null
  imageModelsError?: string | null
  imageModelsLoading?: boolean
  videoModels?: VideoModelConfiguration[] | null
  videoModelsError?: string | null
  videoModelsLoading?: boolean
  onUseResult?: (key: string, source: NodeResultSource) => Promise<void>
  onRetry?: (key: string) => void
  retryDisabled?: boolean
  histories?: WorkflowExecution[]
}

interface NumberFieldProps {
  label: string
  value: unknown
  minimum?: number
  maximum?: number
  placeholder?: string
  onChange: (value: number | null) => void
}

function NumberField({ label, value, minimum, maximum, placeholder, onChange }: NumberFieldProps) {
  return (
    <label className="wf-field">
      <span>{label}</span>
      <input
        type="number"
        step="1"
        min={minimum}
        max={maximum}
        value={typeof value === 'number' ? value : ''}
        placeholder={placeholder}
        onChange={(event) => {
          if (event.target.value === '') {
            onChange(null)
            return
          }
          const parsed = Number(event.target.value)
          if (Number.isSafeInteger(parsed)) {
            const bounded = Math.max(minimum ?? Number.MIN_SAFE_INTEGER, parsed)
            onChange(Math.min(maximum ?? Number.MAX_SAFE_INTEGER, bounded))
          }
        }}
      />
    </label>
  )
}

interface SelectFieldProps {
  label: string
  value: unknown
  options: readonly string[]
  labels?: Record<string, string>
  disabled?: boolean
  disabledOptions?: string[]
  onChange: (value: string) => void
}

function SelectField(props: SelectFieldProps) {
  const { label, value, options, labels, disabled, disabledOptions = [], onChange } = props
  return (
    <label className="wf-field">
      <span>{label}</span>
      <select
        value={typeof value === 'string' ? value : options[0]}
        disabled={disabled}
        onChange={(event) => onChange(event.target.value)}
      >
        {options.map((option) => (
          <option value={option} key={option} disabled={disabledOptions.includes(option)}>
            {labels?.[option] ?? option}
          </option>
        ))}
      </select>
    </label>
  )
}

function InputSources({ graph, node }: { graph: WorkflowGraph; node: WorkflowNode }) {
  const sources = graph.edges.filter((edge) => edge.target === node.id)
  const assetIds = [node.config.assetId, ...(Array.isArray(node.config.referenceAssetIds) ? node.config.referenceAssetIds : [])]
    .filter((id): id is string => typeof id === 'string' && /^[A-Za-z0-9_-]{1,80}$/.test(id))
  return (
    <section className="wf-inspector-section">
      <h3>
        连接来源
        <span>{sources.length + assetIds.length}</span>
      </h3>
      {sources.length === 0 && assetIds.length === 0 && <p className="wf-muted">尚未连接输入节点</p>}
      <div className="wf-source-list">
        {sources.map((edge) => {
          const source = graph.nodes.find((item) => item.id === edge.source)
          if (!source) {
            return null
          }
          return (
            <div className="wf-source" key={edge.id}>
              <div className="wf-source-copy">
                <span className="wf-port-label">{PORT_LABELS[edge.targetHandle ?? 'context']}</span>
                <strong>{source.title}</strong>
                <small>{NODE_TYPE_LABELS[source.type]} · {source.stale ? '需更新' : NODE_STATUS_LABELS[source.status]}</small>
              </div>
              <WorkflowResultView result={source.result} title={source.title} compact />
            </div>
          )
        })}
        {assetIds.map((id, index) => (
          <div className="wf-source" key={`${id}-${index}`}>
            <div className="wf-source-copy">
              <span className="wf-port-label">托管参考图</span>
              <small>素材 {index + 1}</small>
            </div>
            <WorkflowResultView
              result={{ type: 'IMAGE', id, url: `/api/assets/${id}/content` }}
              title={`参考图 ${index + 1}`}
              compact
            />
          </div>
        ))}
      </div>
    </section>
  )
}

interface ConfigFieldsProps {
  node: WorkflowNode
  onChange: (config: Record<string, unknown>) => void
}

function ShotFields({ node, onChange }: ConfigFieldsProps) {
  return (
    <>
      <div className="wf-field-row">
        <NumberField
          label="分镜编号"
          value={node.config.shotNumber}
          minimum={1}
          maximum={2147483647}
          onChange={(value) => onChange({ shotNumber: value })}
        />
        <NumberField
          label="时长 / 秒"
          value={node.config.durationSeconds}
          minimum={1}
          maximum={60}
          onChange={(value) => onChange({ durationSeconds: value })}
        />
      </div>
      <label className="wf-field">
        <span>画面描述</span>
        <textarea
          rows={4}
          maxLength={10000}
          value={String(node.config.visualDescription ?? '')}
          onChange={(event) => onChange({ visualDescription: event.target.value })}
        />
      </label>
      <label className="wf-field">
        <span>动作提示词</span>
        <textarea
          rows={5}
          maxLength={10000}
          value={String(node.config.videoPrompt ?? '')}
          onChange={(event) => onChange({ videoPrompt: event.target.value })}
        />
      </label>
    </>
  )
}

function imageModelKey(model: Pick<ImageModelConfiguration, 'provider' | 'model'>): string {
  return `${model.provider}:${model.model}`
}

function imageParameterChoices(options: readonly string[], value: string, labels: Record<string, string> = {}) {
  const incompatible = !options.includes(value)
  return {
    options: incompatible ? [...options, value] : options,
    labels: incompatible ? { ...labels, [value]: `${labels[value] ?? value}（不兼容）` } : labels,
    disabledOptions: incompatible ? [value] : [],
    incompatible,
  }
}

type ImageFieldsProps = ConfigFieldsProps & Pick<WorkflowInspectorProps,
  'imageModel' | 'imageModelError' | 'imageModelLoading' | 'imageModels' | 'imageModelsError' | 'imageModelsLoading'>

function ImageFields(props: ImageFieldsProps) {
  const { node, onChange, imageModel, imageModels, imageModelError, imageModelsError } = props
  const catalog = imageModels ?? (imageModel ? [imageModel] : [])
  const explicit = typeof node.config.provider === 'string' && typeof node.config.model === 'string'
  const selectedKey = explicit
    ? imageModelKey({ provider: String(node.config.provider), model: String(node.config.model) })
    : 'default'
  const selectedModel = explicit
    ? catalog.find((item) => item.provider === node.config.provider && item.model === node.config.model) ?? null
    : imageModel
  const loading = explicit ? props.imageModelsLoading ?? props.imageModelLoading : props.imageModelLoading
  const error = explicit ? imageModelsError ?? (imageModels === undefined ? imageModelError : null) : imageModelError
  const missing = explicit && !selectedModel && !loading && !error
  const selectedName = selectedModel?.model
    ?? (loading ? '正在读取配置…' : explicit ? String(node.config.model) : '尚未配置')
  const models = catalog.filter((item) => item.model !== null)
  const modelOptions = ['default', ...models.map(imageModelKey)]
  const modelLabels: Record<string, string> = {
    default: imageModel ? `跟随默认（${imageModelLabel(imageModel)}）` : '跟随默认',
    ...Object.fromEntries(models.map((item) => [
      imageModelKey(item), `${imageModelLabel(item)}${item.configured ? '' : ' · 未配置'}`,
    ])),
  }
  if (explicit && !modelOptions.includes(selectedKey)) {
    modelOptions.push(selectedKey)
    modelLabels[selectedKey] = `${String(node.config.model)} · 本机未配置`
  }
  const resolution = String(node.config.resolution ?? '1K')
  const ratio = String(node.config.aspectRatio ?? '16:9')
  const format = String(node.config.outputFormat ?? 'jpg')
  const resolutionChoices = imageParameterChoices(selectedModel?.resolutions ?? IMAGE_RESOLUTIONS, resolution)
  const ratioChoices = imageParameterChoices(selectedModel?.aspectRatios ?? IMAGE_ASPECT_RATIOS, ratio, {
    match_input_image: '跟随参考图',
  })
  const formatChoices = imageParameterChoices(selectedModel?.outputFormats ?? IMAGE_OUTPUT_FORMATS, format, {
    jpg: 'JPG', png: 'PNG',
  })
  const incompatibleFields = [
    resolutionChoices.incompatible ? '分辨率' : null,
    ratioChoices.incompatible ? '图片比例' : null,
    formatChoices.incompatible ? '输出格式' : null,
  ].filter((field) => field !== null)
  const option = selectedModel?.sizes.find((item) => item.resolution === resolution && item.aspectRatio === ratio)
  const disabledResolutions = selectedModel?.sizes
    .filter((item) => item.aspectRatio === ratio && item.blockedReason !== null)
    .map((item) => item.resolution) ?? []
  const disabledRatios = selectedModel?.sizes
    .filter((item) => item.resolution === resolution && item.blockedReason !== null)
    .map((item) => item.aspectRatio) ?? []
  return (
    <>
      <SelectField
        label="生成模型"
        value={selectedKey}
        options={modelOptions}
        labels={modelLabels}
        disabledOptions={missing ? [selectedKey] : []}
        onChange={(value) => {
          if (value === 'default') {
            onChange({ provider: undefined, model: undefined })
            return
          }
          const chosen = models.find((item) => imageModelKey(item) === value)
          if (chosen) {
            onChange({ provider: chosen.provider, model: chosen.model })
          }
        }}
      />
      {!explicit && imageModelsError && <p className="wf-field-help" role="alert">{imageModelsError}</p>}
      {(selectedModel || error || loading || missing) && (
        <section className="wf-image-model" aria-label="当前图片模型">
          <small>当前图片模型</small>
          <strong>{selectedName}</strong>
          {selectedModel && <span>{selectedModel.configured ? '配置已填写' : '未配置 · 配置待补充'}</span>}
          {(error || selectedModel?.configurationMessage) && (
            <p role="alert">{error || selectedModel?.configurationMessage}</p>
          )}
          {missing && <p role="alert">所选图片模型不在本机配置目录中，请重新选择。</p>}
          {incompatibleFields.length > 0 && (
            <p role="alert">当前{incompatibleFields.join('、')}不受所选模型支持，请调整参数。</p>
          )}
          {option?.size && (
            <p>实际尺寸 {option.size.replace('x', ' × ')} · 质量 {selectedModel?.quality ?? '由模型决定'}</p>
          )}
          {option?.blockedReason && <p role="alert">{option.blockedReason}</p>}
        </section>
      )}
      <div className="wf-field-row">
        <SelectField
          label="分辨率"
          value={node.config.resolution ?? '1K'}
          options={resolutionChoices.options}
          labels={resolutionChoices.labels}
          disabledOptions={[...disabledResolutions, ...resolutionChoices.disabledOptions]}
          onChange={(value) => onChange({ resolution: value })}
        />
        <SelectField
          label="输出格式"
          value={node.config.outputFormat ?? 'jpg'}
          options={formatChoices.options}
          labels={formatChoices.labels}
          disabledOptions={formatChoices.disabledOptions}
          onChange={(value) => onChange({ outputFormat: value })}
        />
      </div>
      <SelectField
        label="图片比例"
        value={node.config.aspectRatio ?? '16:9'}
        options={ratioChoices.options}
        disabledOptions={[...disabledRatios, ...ratioChoices.disabledOptions]}
        labels={ratioChoices.labels}
        onChange={(value) => onChange({ aspectRatio: value })}
      />
      <p className="wf-field-help">连接人物、背景与美术资料，或从图片输出连接参考图。</p>
    </>
  )
}

function VideoFields({ graph, node, onChange, videoModels, videoModelsError, videoModelsLoading }:
  ConfigFieldsProps & { graph: WorkflowGraph }
  & Pick<WorkflowInspectorProps, 'videoModels' | 'videoModelsError' | 'videoModelsLoading'>) {
  const model = videoModelOrDefault(node.config.model)
  const options = videoParameterOptions(model)
  const metadata = videoModels?.find(item => item.model === model)
  const hasTail = graph.edges.some(edge => edge.target === node.id && edge.targetHandle === 'lastFrame')
  const adaptive = model === 'seedance-2.5'
    && hasTail
  const linkedShot = graph.edges.filter(edge => edge.target === node.id && edge.targetHandle === 'context')
    .map(edge => graph.nodes.find(source => source.id === edge.source)).find(source => source?.type === 'SHOT')
  const designDuration = linkedShot?.config.durationSeconds
  return (
    <>
      <SelectField
        label="视频模型"
        value={model}
        options={VIDEO_MODELS}
        labels={Object.fromEntries(VIDEO_MODELS.map(value => [value, videoModelLabel(value)]))}
        onChange={(value) => onChange({ model: value })}
      />
      <p className="wf-field-help">
        {videoModelsLoading ? '正在读取视频模型配置…' : metadata
          ? metadata.configured ? `${options.provider === 'runninghub' ? 'RunningHub' : 'Replicate'}配置已填写`
            : metadata.configurationMessage : videoModelsError ?? '视频模型配置状态尚未读取'}
      </p>
      <div className="wf-field-row">
        {options.durations.length ? <SelectField
          label="时长 / 秒"
          value={String(node.config.durationSeconds ?? options.defaultDuration)}
          options={options.durations.map(String)}
          labels={Object.fromEntries(options.durations.map(value => [String(value), `${value} 秒`]))}
          onChange={value => onChange({ durationSeconds: Number(value) })}
        /> : <NumberField
          label="时长 / 秒"
          value={node.config.durationSeconds ?? 5}
          minimum={1}
          maximum={options.maxDuration}
          onChange={(value) => onChange({ durationSeconds: value })}
        />}
        <SelectField
          label="分辨率"
          value={node.config.resolution ?? (options.provider === 'runninghub' ? options.defaultResolution : '720p')}
          options={options.resolutions}
          labels={Object.fromEntries(options.resolutions.map(value => [value, videoResolutionLabel(value)]))}
          onChange={(value) => onChange({ resolution: value })}
        />
      </div>
      <SelectField
        label="视频画幅"
        value={adaptive ? 'adaptive' : node.config.aspectRatio ?? options.defaultAspectRatio}
        options={options.aspectRatios}
        labels={{ adaptive: options.provider === 'runninghub' ? '由首图或输出尺寸决定' : '跟随首帧' }}
        disabled={adaptive || options.provider === 'runninghub'}
        onChange={(value) => onChange({ aspectRatio: value })}
      />
      {adaptive && <p className="wf-field-help">Seedance 2.5 使用尾帧时，画幅自动跟随首帧。</p>}
      {options.outputHint && <p className="wf-field-help">{options.outputHint}</p>}
      {typeof designDuration === 'number' && designDuration !== node.config.durationSeconds
        && <p className="wf-field-help">分镜设计 {designDuration} 秒；本次模型生成 {String(node.config.durationSeconds)} 秒，请核对节奏。</p>}
      {hasTail && !options.supportsLastFrame && <p className="wf-field-help">所选模型不支持尾帧，请移除尾帧连线后执行。</p>}
      {options.supportsSeed && <NumberField
        label="随机种子"
        value={node.config.seed}
        placeholder="留空随机生成"
        onChange={(value) => onChange({ seed: value })}
      />}
      {options.supportsAudioControl ? <label className="wf-checkbox">
        <input
          type="checkbox"
          checked={node.config.generateAudio !== false}
          onChange={(event) => onChange({ generateAudio: event.target.checked })}
        />
        <span>生成音频</span>
      </label> : <p className="wf-field-help">接口未提供音频开关；视频原声以接口结果为准。</p>}
      <p className="wf-field-help">最终提示词上限 {options.maxPromptLength.toLocaleString()} 字符。</p>
      <p className="wf-field-help">首帧、尾帧与参考图来自画布连线；首尾帧和参考图模式互斥。</p>
    </>
  )
}

export default function WorkflowInspector(props: WorkflowInspectorProps) {
  const { graph, selectedNodeId, onChange, onDelete, disabled = false } = props
  const node = graph.nodes.find((item) => item.id === selectedNodeId)
  if (!node) {
    return (
      <aside className="wf-inspector" aria-label="节点属性">
        <div className="wf-pane-heading">
          <h2>节点属性</h2>
          <span>创作细节</span>
        </div>
        <div className="wf-inspector-empty">
          <span className="wf-empty-selection" aria-hidden="true">◇</span>
          <strong>选择一个节点</strong>
          <p>在画布中选中节点，编辑内容、生成参数与输入关系。</p>
          <div className="wf-shortcut">
            <kbd>Shift</kbd>
            <span>框选多个节点</span>
          </div>
        </div>
      </aside>
    )
  }
  const configChange = (config: Record<string, unknown>) => onChange(node.id, { config })
  const retryState = nodeRetryState(node, props.histories ?? [], graph.id)
  return (
    <aside className="wf-inspector" aria-label="节点属性">
      <div className="wf-pane-heading">
        <h2>节点属性</h2>
        <span>{NODE_TYPE_LABELS[node.type]}</span>
      </div>
      <div className="wf-inspector-scroll" key={node.id}>
        <div className="wf-node-meta">
          <span className={`wf-status wf-status-${node.status.toLowerCase()}`}>{NODE_STATUS_LABELS[node.status]}</span>
          {node.stale && <span className="wf-stale">需更新</span>}
          <small>内容版本 {node.revision}</small>
        </div>
        {(isFailedGenerationNode(node) || retryState.canRetry) && props.onRetry && (
          <section className="wf-inspector-section wf-retry-section">
            <WorkflowRetryButton
              nodeKey={node.id}
              title={node.title}
              state={retryState}
              disabled={disabled || props.retryDisabled}
              onRetry={props.onRetry}
            />
            <p className="wf-field-help">按当前配置重试，先查看执行预览；可用的依赖结果将复用。</p>
          </section>
        )}
        <fieldset className="wf-node-fields" disabled={disabled}>
          <label className="wf-field">
            <span>标题</span>
            <input
              value={node.title}
              maxLength={255}
              onChange={(event) => onChange(node.id, { title: event.target.value })}
            />
          </label>
          <label className="wf-field">
            <span>{node.type === 'IMAGE' || node.type === 'VIDEO' ? '生成提示词' : '正文'}</span>
            <textarea
              rows={node.type === 'SHOT' ? 3 : 6}
              maxLength={10000}
              value={node.content}
              placeholder="写下这个节点的创作内容…"
              onChange={(event) => onChange(node.id, { content: event.target.value })}
            />
            <small className="wf-character-count">{node.content.length.toLocaleString()} / 10,000</small>
          </label>
          {node.type === 'SHOT' && <ShotFields node={node} onChange={configChange} />}
          {node.type === 'IMAGE' && (
            <ImageFields
              node={node}
              onChange={configChange}
              imageModel={props.imageModel}
              imageModelError={props.imageModelError}
              imageModelLoading={props.imageModelLoading}
              imageModels={props.imageModels}
              imageModelsError={props.imageModelsError}
              imageModelsLoading={props.imageModelsLoading}
            />
          )}
          {node.type === 'VIDEO' && <VideoFields graph={graph} node={node} onChange={configChange}
            videoModels={props.videoModels} videoModelsError={props.videoModelsError}
            videoModelsLoading={props.videoModelsLoading} />}
          {node.type === 'RENDER' && (
            <div className="wf-render-spec">
              <strong>成片规格</strong>
              <span>
                854 × 480
                <i>·</i>
                24 帧 / 秒
              </span>
              <p>按分镜顺序拼接已连接的视频片段，保留生成音频。</p>
            </div>
          )}
        </fieldset>
        {(node.type === 'IMAGE' || node.type === 'VIDEO') && (
          <p className="wf-field-help">这些参数用于后续生成；已有产物请在历史结果中选择采用。</p>
        )}
        <InputSources graph={graph} node={node} />
        {node.result && (
          <section className="wf-inspector-section">
            <h3>
              当前采用结果
              {node.stale && <span>需更新</span>}
            </h3>
            <WorkflowResultView result={node.result} title={node.title} download />
          </section>
        )}
        {(node.type === 'IMAGE' || node.type === 'VIDEO') && (
          <WorkflowResultHistory key={`${graph.id}/${node.id}`} workflowId={graph.id} node={node}
            disabled={disabled} onUseResult={props.onUseResult} />
        )}
        <button className="wf-button wf-delete-node" disabled={disabled} onClick={() => onDelete(node.id)}>删除节点</button>
      </div>
    </aside>
  )
}
