import { useEffect, useState, useSyncExternalStore } from 'react'
import { WorkflowSession } from './session'
import { getImageModelConfiguration, getImageModelConfigurations } from './api'
import type { ImageModelConfiguration } from './types'

/** 轮询不重叠；卸载或切换流程时清理计时器并忽略旧响应。 */
export function useWorkflow() {
  const [session] = useState(() => new WorkflowSession())
  const snapshot = useSyncExternalStore(session.subscribe, session.getSnapshot, session.getSnapshot)
  const workflowId = snapshot.draft.graph?.id
  const selectionVersion = snapshot.draft.selectionVersion
  const [imageConfiguration, setImageConfiguration] = useState<{
    model: ImageModelConfiguration | null
    error: string | null
    loading: boolean
  }>({ model: null, error: null, loading: true })
  const [imageConfigurations, setImageConfigurations] = useState<{
    models: ImageModelConfiguration[] | null
    error: string | null
    loading: boolean
  }>({ models: null, error: null, loading: true })

  useEffect(() => {
    let stopped = false
    const controller = new AbortController()
    void getImageModelConfiguration(controller.signal).then((model) => {
      if (!stopped) setImageConfiguration({ model, error: null, loading: false })
    }).catch(() => {
      if (!stopped) setImageConfiguration({ model: null, error: '图片模型配置读取失败，请刷新页面', loading: false })
    })
    void getImageModelConfigurations(controller.signal).then((models) => {
      if (!stopped) setImageConfigurations({ models, error: null, loading: false })
    }).catch(() => {
      if (!stopped) {
        setImageConfigurations({ models: null, error: '图片模型目录读取失败，请刷新页面', loading: false })
      }
    })
    return () => {
      stopped = true
      controller.abort()
    }
  }, [])

  useEffect(() => {
    let stopped = false
    let timer: ReturnType<typeof setTimeout> | undefined
    const poll = async () => {
      await session.poll()
      if (!stopped) {
        timer = setTimeout(() => void poll(), 3000)
      }
    }
    if (workflowId) {
      void poll()
    }
    return () => {
      stopped = true
      clearTimeout(timer)
    }
  }, [session, workflowId, selectionVersion])

  useEffect(() => () => session.invalidate(), [session])

  return {
    session, snapshot,
    imageModel: imageConfiguration.model,
    imageModelError: imageConfiguration.error,
    imageModelLoading: imageConfiguration.loading,
    imageModels: imageConfigurations.models,
    imageModelsError: imageConfigurations.error,
    imageModelsLoading: imageConfigurations.loading,
  }
}
