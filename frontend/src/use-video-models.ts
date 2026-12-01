import { useEffect, useState } from 'react'
import { api } from './api'
import type { VideoModelConfiguration } from './video-models'

/** 两个工作台都通过后端读取公开配置状态，浏览器不持有API Key。 */
export function useVideoModels() {
  const [models, setModels] = useState<VideoModelConfiguration[] | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [loading, setLoading] = useState(true)
  useEffect(() => {
    let active = true
    api.listVideoModels().then(result => {
      if (active) setModels(result)
    }).catch(reason => {
      if (active) setError(reason instanceof Error ? reason.message : '视频模型配置读取失败')
    }).finally(() => {
      if (active) setLoading(false)
    })
    return () => { active = false }
  }, [])
  return { models, error, loading }
}
