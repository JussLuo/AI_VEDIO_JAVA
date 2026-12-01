export interface SoundVoice {
  key: string
  name: string
  voiceId: string
  speed: number
}
export interface SoundLine {
  key: string
  roleKey: string
  text: string
  startSeconds: number
  endSeconds: number
  sourceLineKey: string | null
  telephone: boolean
  emotion: string
}
export interface SoundClip {
  videoNodeKey: string
  videoTaskId: string
  shotNumber: number
  durationSeconds: number
  lines: SoundLine[]
  effectsPrompt: string
  effectsVolume: number
}
export interface SoundPlan {
  workflowId: string
  workflowRevision: number
  revision: number
  voices: SoundVoice[]
  clips: SoundClip[]
  musicPrompt: string
  musicVolume: number
  issues: string[]
}
export interface SoundRequest {
  expectedRevision: number
  videoNodeKeys: string[]
  requestId: string
}
export interface SoundPreview {
  workflowId: string
  planRevision: number
  clipCount: number
  dialogueTaskCount: number
  effectTaskCount: number
  musicTaskCount: number
  reusedTaskCount: number
  blockedReasons: string[]
}
export interface SoundTask {
  id: string
  key: string
  type: string
  status: string
  text: string
  resultUrl: string | null
  errorMessage: string | null
  reused: boolean
  retryable: boolean
}
export interface SoundExecution {
  id: string
  workflowId: string
  status: string
  createdAt: string
  tasks: SoundTask[]
  resultUrl: string | null
  errorMessage: string | null
}
export interface SoundModels {
  configured: boolean
  configurationMessage: string
  voices: { voiceId: string; label: string }[]
  models: { type: string; model: string; label: string }[]
}
export interface SoundClient {
  getPlan(id: string): Promise<SoundPlan>
  models(): Promise<SoundModels>
  histories(id: string): Promise<SoundExecution[]>
  saveVoices(id: string, voices: SoundVoice[]): Promise<SoundVoice[]>
  savePlan(id: string, plan: SoundPlan): Promise<SoundPlan>
  preview(id: string, request: SoundRequest): Promise<SoundPreview>
  create(id: string, request: SoundRequest): Promise<SoundExecution>
  getExecution(id: string): Promise<SoundExecution>
  retry(id: string, taskId: string): Promise<SoundExecution>
  retryAll(id: string, requestId: string): Promise<SoundExecution>
}
