import { parseVideoModelConfigurations, type VideoModel, type VideoModelConfiguration } from './video-models'

export type Project = { id: string; name: string; description?: string }
export type Script = { id: string; projectId: string; title: string; content: string; status: string }
export type ShotInput = { shotNumber: number; visualDescription: string; videoPrompt: string; durationSeconds: number }
export type Shot = ShotInput & { id: string; scriptId: string }
export type Asset = { id: string; shotId?: string; name: string; mimeType: string }
export type VideoTask = { id: string; shotId: string; model?: string; status: string; errorMessage?: string }
export type VideoParameters = {
  model: VideoModel; prompt: string; durationSeconds: number;
  resolution: string; aspectRatio: string; generateAudio: boolean; seed: number | null;
  assetId: string | null; lastFrameAssetId: string | null; referenceAssetId: string | null;
}
export type RenderTask = { id: string; scriptId: string; status: string; errorMessage?: string }

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await fetch(`/api${path}`, init)
  if (!response.ok) {
    throw new Error(`请求失败（HTTP ${response.status}）`)
  }
  return response.json() as Promise<T>
}

function json(method: string, body: unknown): RequestInit {
  return { method, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) }
}

export const api = {
  listVideoModels: async (): Promise<VideoModelConfiguration[]> =>
    parseVideoModelConfigurations(await request<unknown>('/video-models')),
  listProjects: () => request<Project[]>('/projects'),
  createProject: (name: string) => request<Project>('/projects', json('POST', { name })),
  listScripts: (projectId: string) => request<Script[]>(`/projects/${projectId}/scripts`),
  createScript: (projectId: string, title: string, content: string) =>
    request<Script>(`/projects/${projectId}/scripts`, json('POST', { title, content })),
  updateScript: (script: Script) =>
    request<Script>(`/scripts/${script.id}`, json('PUT', {
      title: script.title,
      content: script.content,
      status: script.status,
    })),
  listShots: (scriptId: string) => request<Shot[]>(`/scripts/${scriptId}/shots`),
  generateDrafts: (scriptId: string) =>
    request<ShotInput[]>(`/scripts/${scriptId}/shot-drafts`, { method: 'POST' }),
  createShot: (scriptId: string, shot: ShotInput) =>
    request<Shot>(`/scripts/${scriptId}/shots`, json('POST', shot)),
  createShots: (scriptId: string, shots: ShotInput[]) =>
    request<Shot[]>(`/scripts/${scriptId}/shots/batch`, json('POST', shots)),
  updateShot: (shot: Shot) => request<Shot>(`/shots/${shot.id}`, json('PUT', shot)),
  listAssets: (projectId: string) => request<Asset[]>(`/projects/${projectId}/assets`),
  uploadImage: (projectId: string, shotId: string, file: File) => {
    const body = new FormData()
    body.append('shotId', shotId)
    body.append('assetType', 'IMAGE')
    body.append('name', file.name)
    body.append('file', file)
    return request<Asset>(`/projects/${projectId}/assets/upload`, { method: 'POST', body })
  },
  listVideoTasks: (shotId: string) => request<VideoTask[]>(`/shots/${shotId}/video-tasks`),
  createVideoTask: (shotId: string, parameters: VideoParameters) =>
    request<VideoTask>(`/shots/${shotId}/video-tasks`, json('POST', parameters)),
  listRenders: (scriptId: string) => request<RenderTask[]>(`/scripts/${scriptId}/renders`),
  createRender: (scriptId: string, videoTaskIds: string[]) =>
    request<RenderTask>(`/scripts/${scriptId}/renders`, json('POST', { videoTaskIds })),
}
