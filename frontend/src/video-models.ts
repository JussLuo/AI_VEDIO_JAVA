/** 视频模型标识与实际接口能力，与后端VideoModelCatalog保持一致。 */
export const VIDEO_MODELS = [
  'seedance-2.0', 'seedance-2.5', 'rh-wan2.2', 'rh-hailuo2.3-fast', 'rh-kling2.5-std', 'rh-kling2.5-pro',
] as const
export type VideoModel = typeof VIDEO_MODELS[number]
/** 新建节点与新视频请求的默认型号，历史记录不按此值迁移。 */
export const DEFAULT_VIDEO_MODEL: VideoModel = 'rh-kling2.5-pro'
export const VIDEO_RESOLUTIONS = [
  '480p', '720p', '1080p', '4k', '832x480', '480x832', '1280x720', '720x1280',
  '1920x1024', '1024x1920', 'auto', 'model-default',
] as const
export const VIDEO_ASPECT_RATIOS = ['16:9', '4:3', '1:1', '3:4', '9:16', '21:9', '9:21', 'adaptive'] as const

export interface VideoModelDefinition {
  model: VideoModel
  label: string
  provider: 'replicate' | 'runninghub'
  durations: readonly number[]
  maxDuration: number
  resolutions: readonly string[]
  aspectRatios: readonly string[]
  defaultDuration: number
  defaultResolution: string
  defaultAspectRatio: string
  requiresImage: boolean
  supportsLastFrame: boolean
  supportsAudioControl: boolean
  supportsSeed: boolean
  minPromptLength: number
  maxPromptLength: number
  outputHint: string
}

export interface VideoModelConfiguration extends VideoModelDefinition {
  configured: boolean
  configurationMessage: string | null
}

const base: Omit<VideoModelDefinition, 'model' | 'label'> = {
  provider: 'replicate', durations: [], maxDuration: 15,
  resolutions: ['480p', '720p', '1080p', '4k'], aspectRatios: VIDEO_ASPECT_RATIOS,
  defaultDuration: 5, defaultResolution: '480p', defaultAspectRatio: '16:9',
  requiresImage: false, supportsLastFrame: true, supportsAudioControl: true, supportsSeed: true,
  minPromptLength: 1, maxPromptLength: 4000, outputHint: '',
}
const rhBase = {
  ...base, provider: 'runninghub' as const, durations: [5, 10], maxDuration: 10,
  resolutions: ['model-default'], aspectRatios: ['adaptive'], defaultResolution: 'model-default',
  defaultAspectRatio: 'adaptive', requiresImage: true, supportsAudioControl: false,
  supportsSeed: false, maxPromptLength: 2000,
}
const definitions: Record<VideoModel, VideoModelDefinition> = {
  'seedance-2.0': { ...base, model: 'seedance-2.0', label: 'Seedance 2.0' },
  'seedance-2.5': {
    ...base, model: 'seedance-2.5', label: 'Seedance 2.5', maxDuration: 30,
    resolutions: ['480p', '720p'], aspectRatios: VIDEO_ASPECT_RATIOS.filter(ratio => ratio !== '9:21'),
  },
  'rh-wan2.2': {
    ...rhBase, model: 'rh-wan2.2', label: '万相 2.2 · RunningHub', durations: [5, 8], maxDuration: 8,
    resolutions: ['832x480', '480x832', '1280x720', '720x1280', '1920x1024', '1024x1920', 'auto'],
    defaultResolution: '1280x720', maxPromptLength: 20000,
    outputHint: '画幅由输出尺寸决定；时长按文档枚举5/8秒映射',
  },
  'rh-hailuo2.3-fast': {
    ...rhBase, model: 'rh-hailuo2.3-fast', label: '海螺 2.3 Fast · RunningHub', durations: [6, 10],
    defaultDuration: 6, supportsLastFrame: false, minPromptLength: 5,
    outputHint: '接口固定768P，画幅由首图决定',
  },
  'rh-kling2.5-std': {
    ...rhBase, model: 'rh-kling2.5-std', label: '可灵 2.5 Turbo 标准 · RunningHub', supportsLastFrame: false,
    outputHint: '标准版固定输出档，画幅由首图决定',
  },
  'rh-kling2.5-pro': {
    ...rhBase, model: 'rh-kling2.5-pro', label: '可灵 2.5 Turbo 专业 · RunningHub',
    outputHint: '输出规格由接口决定，支持可选尾帧',
  },
}

export function isVideoModel(value: unknown): value is VideoModel {
  return typeof value === 'string' && (VIDEO_MODELS as readonly string[]).includes(value)
}

export function videoModelOrDefault(value: unknown): VideoModel {
  if (value === undefined || value === null) return DEFAULT_VIDEO_MODEL
  if (!isVideoModel(value)) throw new Error('不支持的视频模型')
  return value
}

export function videoModelLabel(value: unknown): string {
  if (isVideoModel(value)) return definitions[value].label
  return typeof value === 'string' ? value : definitions[DEFAULT_VIDEO_MODEL].label
}

export function videoResolutionLabel(value: string): string {
  if (value === 'model-default') return '接口默认'
  if (value === 'auto') return '自动'
  return value.replace('x', ' × ')
}

export function videoParameterOptions(model: VideoModel): VideoModelDefinition {
  const definition = definitions[model]
  return {
    ...definition, durations: [...definition.durations],
    resolutions: [...definition.resolutions], aspectRatios: [...definition.aspectRatios],
  }
}

export function nearestVideoDuration(model: VideoModel, value: number): number {
  const definition = definitions[model]
  if (!definition.durations.length) return Math.min(definition.maxDuration, Math.max(1, Math.trunc(value)))
  return definition.durations.reduce((best, candidate) =>
    Math.abs(candidate - value) < Math.abs(best - value) ? candidate : best, definition.durations[0])
}

/** 仅调整视频生成参数，调用者保留已有分镜正文、设计时长和连线。 */
export function normalizeVideoConfig(config: Record<string, unknown>, hasLastFrame: boolean) {
  const model = videoModelOrDefault(config.model)
  const definition = definitions[model]
  const duration = typeof config.durationSeconds === 'number' ? config.durationSeconds : definition.defaultDuration
  const result: Record<string, unknown> = {
    ...config, model, durationSeconds: nearestVideoDuration(model, duration),
    resolution: definition.resolutions.includes(String(config.resolution)) ? config.resolution
      : definition.provider === 'replicate' ? '720p' : definition.defaultResolution,
    aspectRatio: model === 'seedance-2.5' && hasLastFrame ? 'adaptive'
      : definition.aspectRatios.includes(String(config.aspectRatio)) ? config.aspectRatio : definition.defaultAspectRatio,
  }
  if (!definition.supportsAudioControl) result.generateAudio = false
  if (!definition.supportsSeed) delete result.seed
  return result
}

/** 文件导入只验证已提供的参数，素材与密钥由执行预览确认。 */
export function videoConfigError(model: VideoModel, config: Record<string, unknown>): string | null {
  const definition = definitions[model]
  const duration = config.durationSeconds
  if (duration !== undefined && duration !== null
    && (typeof duration !== 'number' || !Number.isSafeInteger(duration) || duration < 1
      || duration > definition.maxDuration || definition.durations.length > 0 && !definition.durations.includes(duration))) {
    return definition.durations.length
      ? `${definition.label} 配置仅支持 ${definition.durations.join('、')} 秒`
      : `${definition.label} 配置时长不能超过 ${definition.maxDuration} 秒`
  }
  if (config.resolution !== undefined && config.resolution !== null
    && !definition.resolutions.includes(String(config.resolution))) {
    return `${definition.label} 配置仅支持 ${definition.resolutions.join(' 或 ')} 分辨率`
  }
  if (config.aspectRatio !== undefined && config.aspectRatio !== null
    && !definition.aspectRatios.includes(String(config.aspectRatio))) return `${definition.label} 配置不支持此画幅`
  if (!definition.supportsAudioControl && config.generateAudio === true) return `${definition.label} 接口未提供音频开关`
  if (!definition.supportsSeed && config.seed !== undefined && config.seed !== null) return `${definition.label} 接口未提供随机种子`
  return null
}

/** 只复制公开目录的已知状态；未知字段不会进入工作台状态或导出数据。 */
export function parseVideoModelConfigurations(value: unknown): VideoModelConfiguration[] {
  if (!Array.isArray(value) || !value.length || value.length > VIDEO_MODELS.length) throw new Error('视频模型目录格式无效')
  const ids = new Set<VideoModel>()
  return value.map(item => {
    if (!item || typeof item !== 'object' || Array.isArray(item)) throw new Error('视频模型目录包含无效配置')
    const data = item as Record<string, unknown>
    const model = data.model
    const message = data.configurationMessage
    if (!isVideoModel(model) || ids.has(model) || data.provider !== definitions[model].provider
      || typeof data.configured !== 'boolean' || message !== null && typeof message !== 'string') {
      throw new Error('视频模型目录包含无效或重复配置')
    }
    ids.add(model)
    return {
      ...videoParameterOptions(model), configured: data.configured,
      configurationMessage: message === null ? null : message.slice(0, 300),
    }
  })
}
