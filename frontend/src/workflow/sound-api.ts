import type { SoundClient } from './sound-types'

async function request<T>(path: string, method = 'GET', body?: unknown): Promise<T> {
  const response = await fetch(`/api${path}`, {
    method,
    ...(body === undefined ? {} : {
      headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body),
    }),
  })
  if (!response.ok) {
    let message = `声音请求失败（HTTP ${response.status}）`
    try {
      const error = await response.json()
      if (typeof error?.message === 'string') message = error.message
    } catch {
      // 非 JSON 错误保留中文 HTTP 提示。
    }
    throw new Error(message)
  }
  return response.json() as Promise<T>
}
const workflow = (id: string) => `/workflows/${encodeURIComponent(id)}`
const execution = (id: string) => `/sound-executions/${encodeURIComponent(id)}`
export const soundApi: SoundClient = {
  getPlan: id => request(`${workflow(id)}/sound-plans`),
  models: () => request('/sound-models'),
  histories: id => request(`${workflow(id)}/sound-executions`),
  saveVoices: (id, voices) => request(`/projects/${encodeURIComponent(id)}/voices`, 'PUT', voices),
  savePlan: (id, plan) => request(`${workflow(id)}/sound-plans`, 'PUT', plan),
  preview: (id, input) => request(`${workflow(id)}/sound-previews`, 'POST', input),
  create: (id, input) => request(`${workflow(id)}/sound-executions`, 'POST', input),
  getExecution: id => request(execution(id)),
  retry: (id, taskId) => request(`${execution(id)}/tasks/${encodeURIComponent(taskId)}/retries`, 'POST'),
  retryAll: (id, requestId) => request(`${execution(id)}/retries`, 'POST', { requestId }),
}

/** 仅播放后端受控内容；供应商地址和本机路径不能进入播放器。 */
export function soundContentUrl(value: string | null | undefined): string | undefined {
  return value && /^\/api\/sound-(?:tasks|executions)\/[A-Za-z0-9_-]+\/content$/.test(value)
    ? value : undefined
}
