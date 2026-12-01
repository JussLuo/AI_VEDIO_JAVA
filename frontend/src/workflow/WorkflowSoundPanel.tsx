import { useEffect, useRef, useState } from 'react'
import { soundApi, soundContentUrl } from './sound-api'
import type { SoundClient, SoundExecution, SoundLine, SoundModels, SoundPlan, SoundPreview, SoundRequest } from './sound-types'
import './sound.css'

interface Props {
  workflowId: string
  projectId: string
  workflowRevision: number
  graphDirty: boolean
  onClose: () => void
  client?: SoundClient
}
const statuses: Record<string, string> = {
  QUEUED: '等待执行', WAITING: '等待执行', RUNNING: '处理中', SUCCEEDED: '已完成',
  FAILED: '失败', BLOCKED: '依赖阻塞', NEEDS_REVIEW: '待核对',
}
const emotions = [
  ['neutral', '平静'], ['happy', '开心'], ['sad', '悲伤'], ['angry', '愤怒'],
  ['fearful', '害怕'], ['disgusted', '厌恶'], ['surprised', '惊讶'],
]
interface PendingConfirmation {
  request: SoundRequest
  preview: SoundPreview
}
function hasActiveTasks(execution: SoundExecution) {
  if (execution.tasks.some(task => task.status === 'RUNNING')) return true
  if (execution.status === 'NEEDS_REVIEW' || execution.tasks.some(task => task.status === 'NEEDS_REVIEW')) return false
  return ['RUNNING', 'QUEUED', 'WAITING'].includes(execution.status)
    || execution.tasks.some(task => ['QUEUED', 'WAITING'].includes(task.status))
}
function confirmationKey(workflowId: string) {
  return `sound-pending-${workflowId}`
}
function retryConfirmationKey(executionId: string) {
  return `sound-retry-pending-${executionId}`
}
function readRetryConfirmation(executionId: string): string | null {
  try {
    const value = sessionStorage.getItem(retryConfirmationKey(executionId))
    return value && /^[A-Za-z0-9_-]{1,80}$/.test(value) ? value : null
  } catch {
    return null
  }
}
function retryableTaskCount(execution: SoundExecution) {
  return execution.tasks.filter(task => task.status === 'FAILED' && task.retryable === true).length
}
function taskCounts(execution: SoundExecution) {
  const count = (values: string[]) => execution.tasks.filter(task => values.includes(task.status)).length
  return `排队 ${count(['QUEUED', 'WAITING'])} · 生成 ${count(['RUNNING'])} · 成功 ${count(['SUCCEEDED'])}`
    + ` · 失败 ${count(['FAILED'])} · 待核对 ${count(['NEEDS_REVIEW'])}`
}
function readConfirmation(workflowId: string): PendingConfirmation | null {
  try {
    const value = JSON.parse(sessionStorage.getItem(confirmationKey(workflowId)) ?? 'null') as PendingConfirmation | null
    if (value?.preview.workflowId !== workflowId || !value.request
      || !Number.isSafeInteger(value.request.expectedRevision) || value.request.expectedRevision < 1
      || !/^[A-Za-z0-9_-]{1,80}$/.test(value.request.requestId)
      || !Array.isArray(value.request.videoNodeKeys) || value.request.videoNodeKeys.length < 1
      || value.request.videoNodeKeys.length > 100
      || new Set(value.request.videoNodeKeys).size !== value.request.videoNodeKeys.length
      || value.request.videoNodeKeys.some(key => typeof key !== 'string' || !/^[A-Za-z0-9_-]{1,80}$/.test(key))
      || value.preview.planRevision !== value.request.expectedRevision
      || !Array.isArray(value.preview.blockedReasons)
      || value.preview.blockedReasons.some(reason => typeof reason !== 'string')) {
      return null
    }
    return value
  } catch {
    return null
  }
}

/** 声音计划独立于画布，只在明确确认后创建收费批次。 */
export default function WorkflowSoundPanel({ workflowId, projectId, workflowRevision, graphDirty, onClose, client = soundApi }: Props) {
  const [plan, setPlan] = useState<SoundPlan | null>(null)
  const [models, setModels] = useState<SoundModels | null>(null)
  const [histories, setHistories] = useState<SoundExecution[]>([])
  const [selected, setSelected] = useState<string[]>([])
  const [preview, setPreview] = useState<SoundPreview | null>(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [loading, setLoading] = useState(true)
  const [notice, setNotice] = useState('')
  const [pendingSubmission, setPendingSubmission] = useState(false)
  const [confirmationDurable, setConfirmationDurable] = useState(true)
  const [pendingRetries, setPendingRetries] = useState<Record<string, string>>({})
  const [retryConfirmationDurable, setRetryConfirmationDurable] = useState(true)
  const retryRequests = useRef<Record<string, string>>({})
  const requestRef = useRef<SoundRequest | null>(null)
  const alive = useRef(true)
  const generation = useRef(0)
  const operation = useRef(false)

  useEffect(() => {
    generation.current += 1
    alive.current = true
    let stopped = false
    operation.current = false
    setBusy(false)
    setPlan(null)
    setModels(null)
    setHistories([])
    setSelected([])
    setPendingSubmission(false)
    setConfirmationDurable(true)
    setPendingRetries({})
    setRetryConfirmationDurable(true)
    retryRequests.current = {}
    setNotice('')
    setPreview(null)
    requestRef.current = null
    if (graphDirty) {
      setLoading(false)
      return () => { alive.current = false }
    }
    setLoading(true)
    void Promise.all([client.getPlan(workflowId), client.models(), client.histories(workflowId)])
      .then(([value, catalog, history]) => {
        if (stopped) return
        setPlan(value)
        setModels(catalog)
        setHistories(history)
        const retries: Record<string, string> = {}
        for (const item of history) {
          const requestId = readRetryConfirmation(item.id)
          if (requestId) retries[item.id] = requestId
        }
        retryRequests.current = retries
        setPendingRetries(retries)
        setSelected(value.clips.slice(0, 100).map(clip => clip.videoNodeKey))
        const pending = readConfirmation(workflowId)
        if (pending) {
          requestRef.current = pending.request
          setPreview(pending.preview)
          setSelected(pending.request.videoNodeKeys)
          setPendingSubmission(true)
          setNotice('上次提交响应待核对，再次确认将沿用原请求标识，不创建重复批次')
        }
        setError('')
      }).catch(reason => {
        if (!stopped) setError(reason instanceof Error ? reason.message : '声音计划读取失败')
      }).finally(() => { if (!stopped) setLoading(false) })
    return () => {
      stopped = true
      alive.current = false
    }
  }, [client, workflowId, workflowRevision, graphDirty])

  useEffect(() => {
    let stopped = false
    let timer: ReturnType<typeof setTimeout> | undefined
    const poll = async () => {
      try {
        const active = histories.filter(hasActiveTasks)
        const values = await Promise.all(active.map(item => client.getExecution(item.id)))
        if (!stopped && values.length) {
          setHistories(current => current.map(item => values.find(value => value.id === item.id) ?? item))
        }
      } catch (reason) {
        if (!stopped) setError(reason instanceof Error ? reason.message : '声音进度读取失败')
      }
      if (!stopped) timer = setTimeout(() => void poll(), 3000)
    }
    if (!graphDirty && histories.some(hasActiveTasks)) {
      timer = setTimeout(() => void poll(), 3000)
    }
    return () => {
      stopped = true
      clearTimeout(timer)
    }
  }, [client, histories, graphDirty])

  function edit(value: SoundPlan) {
    setPlan(value)
    setPreview(null)
    requestRef.current = null
    setNotice('声音计划已修改，请保存并重新预览')
  }
  function lineChange(clipKey: string, lineKey: string, patch: Partial<SoundLine>) {
    if (!plan) return
    edit({ ...plan, clips: plan.clips.map(clip => clip.videoNodeKey !== clipKey ? clip : {
      ...clip, lines: clip.lines.map(line => line.key === lineKey ? { ...line, ...patch } : line),
    }) })
  }
  async function run(action: (current: () => boolean) => Promise<void>) {
    if (operation.current || graphDirty) return
    operation.current = true
    setBusy(true)
    setError('')
    const token = generation.current
    const current = () => alive.current && generation.current === token
    try { await action(current) }
    catch (reason) {
      if (current()) setError(reason instanceof Error ? reason.message : '声音操作失败')
    } finally {
      if (current()) {
        operation.current = false
        setBusy(false)
      }
    }
  }
  async function save(forPreview: boolean) {
    if (!plan) return
    await run(async current => {
      if (plan.issues.length > 0) throw new Error('请先核对并清除待核对项')
      if (pendingSubmission) throw new Error('上次提交尚待核对，请沿用原请求标识确认')
      if (forPreview && (selected.length < 1 || selected.length > 100)) throw new Error('请选择1至100个镜头')
      await client.saveVoices(projectId, plan.voices)
      if (!current()) return
      const saved = await client.savePlan(workflowId, plan)
      if (!current()) return
      setPlan(saved)
      setPreview(null)
      requestRef.current = null
      setNotice('声音计划已保存')
      if (forPreview) {
        const input = { expectedRevision: saved.revision, videoNodeKeys: [...selected], requestId: crypto.randomUUID() }
        requestRef.current = input
        const value = await client.preview(workflowId, input)
        if (current()) setPreview(value)
      }
    })
  }
  function mergeExecution(value: SoundExecution, current: () => boolean) {
    if (current()) setHistories(histories => [value, ...histories.filter(item => item.id !== value.id)])
  }
  async function retryAll(item: SoundExecution) {
    await run(async current => {
      const existing = retryRequests.current[item.id]
      if (!existing && item.tasks.some(task => task.status === 'NEEDS_REVIEW')) {
        throw new Error('请先处理待核对任务，再重试明确失败项')
      }
      if (!existing && retryableTaskCount(item) === 0) return
      const requestId = existing ?? crypto.randomUUID()
      retryRequests.current = { ...retryRequests.current, [item.id]: requestId }
      setPendingRetries(retryRequests.current)
      try {
        sessionStorage.setItem(retryConfirmationKey(item.id), requestId)
      } catch {
        if (!existing) {
          const remaining = { ...retryRequests.current }
          delete remaining[item.id]
          retryRequests.current = remaining
          setPendingRetries(remaining)
          throw new Error('浏览器无法保存幂等标识，尚未发送重试请求；请恢复会话存储后重试')
        }
        setRetryConfirmationDurable(false)
        setNotice('浏览器无法保存重试确认标识，请保留面板并沿用原请求确认排队结果')
      }
      const value = await client.retryAll(item.id, requestId)
      if (!current()) return
      const remaining = { ...retryRequests.current }
      delete remaining[item.id]
      retryRequests.current = remaining
      setPendingRetries(remaining)
      try {
        sessionStorage.removeItem(retryConfirmationKey(item.id))
      } catch {
        // 存储不可用时，当前面板仍使用内存中的确认标识保护重复提交。
      }
      mergeExecution(value, current)
      setNotice('失败任务已加入重试队列，后台按并发上限依次执行')
    })
  }
  const disabled = busy || graphDirty
  const editingDisabled = disabled || pendingSubmission
  const lines = plan?.clips.flatMap(clip => clip.lines.map(line => ({ clip, line }))) ?? []
  return (
    <div className="wf-sound-overlay">
      <section className="wf-sound-panel" role="dialog" aria-modal="true" aria-labelledby="sound-title">
        <header><div><h2 id="sound-title">声音制作</h2><p>角色对白、环境音效与配乐 · 保留当前视频画面</p></div>
          <button className="wf-button" disabled={busy || (pendingSubmission && !confirmationDurable)
            || (Object.keys(pendingRetries).length > 0 && !retryConfirmationDurable)}
            onClick={onClose}>关闭声音面板</button></header>
        {error && <p role="alert" className="wf-sound-error">{error}</p>}
        {pendingSubmission && <section className="wf-sound-issues">
          <h3>提交结果待核对</h3>
          <p>请先检查下方声音批次及供应商平台记录。再次确认执行会沿用原请求标识。</p>
          <p>只有确认原请求未创建批次、供应商也未生成任务时，才能解除锁定并重新编辑。</p>
          <button className="wf-button" disabled={disabled} onClick={() => void run(async current => {
            const values = await client.histories(workflowId)
            if (current()) setHistories(values)
          })}>查询声音批次</button>
          <button className="wf-button" disabled={disabled} onClick={() => {
            try {
              sessionStorage.removeItem(confirmationKey(workflowId))
            } catch {
              // 用户明确核对后解除当前页面锁定，会话存储不可用不会自动提交。
            }
            setPendingSubmission(false)
            setConfirmationDurable(true)
            setPreview(null)
            requestRef.current = null
            setNotice('已按人工核对结果解除锁定，请修改后重新保存预览')
          }}>已核对未创建，重新编辑</button>
        </section>}
        {graphDirty ? <p role="alert">请先保存工作流，再打开声音制作面板。</p> : loading ? <p>读取声音计划…</p> : plan && <>
          {models && !models.configured && <p role="alert">{models.configurationMessage}</p>}
          <fieldset disabled={editingDisabled}><legend>角色固定声线</legend>
            {plan.voices.map(voice => <div className="wf-sound-row" key={voice.key}>
              <strong>{voice.name}</strong>
              <label>音色<select aria-label={`${voice.name}音色`} value={voice.voiceId} onChange={event => edit({
                ...plan, voices: plan.voices.map(item => item.key === voice.key ? { ...item, voiceId: event.target.value } : item),
              })}>{models?.voices.map(item => <option key={item.voiceId} value={item.voiceId}>{item.label}</option>)}</select></label>
              <label>语速<input type="number" min="0.5" max="2" step="0.05" value={voice.speed}
                onChange={event => edit({ ...plan, voices: plan.voices.map(item => item.key === voice.key
                  ? { ...item, speed: Number(event.target.value) } : item) })} /></label>
            </div>)}
          </fieldset>
          {plan.issues.length > 0 && <section className="wf-sound-issues"><h3>待核对项</h3>
            <ul>{plan.issues.map((item, index) => <li key={index}>{item}</li>)}</ul>
            <button className="wf-button" disabled={editingDisabled} onClick={() => edit({ ...plan, issues: [] })}>已核对并清除待核对项</button>
          </section>}
          <div className="wf-sound-row"><h3>逐镜声音计划 · 已选 {selected.length} / 100</h3>
            <button className="wf-button" disabled={editingDisabled} onClick={() => {
              setSelected(plan.clips.slice(0, 100).map(clip => clip.videoNodeKey))
              setPreview(null)
              requestRef.current = null
            }}>选择全部镜头</button>
            <button className="wf-button" disabled={editingDisabled} onClick={() => {
              setSelected([])
              setPreview(null)
              requestRef.current = null
            }}>清空选择</button>
          </div>
          {plan.clips.length === 0 && <p>暂无可用视频，请先生成并选用镜头视频。</p>}
          {plan.clips.map(clip => <fieldset key={clip.videoNodeKey} disabled={editingDisabled}>
            <legend><label><input type="checkbox" checked={selected.includes(clip.videoNodeKey)}
              onChange={event => {
                setSelected(current => event.target.checked ? [...current, clip.videoNodeKey] : current.filter(key => key !== clip.videoNodeKey))
                setPreview(null)
                requestRef.current = null
              }} />镜头 {clip.shotNumber} · {clip.durationSeconds.toFixed(2)} 秒</label></legend>
            {clip.lines.map(line => <div className="wf-sound-line" key={line.key}>
              <div className="wf-sound-row">
                <label>角色<select value={line.roleKey} onChange={event => lineChange(clip.videoNodeKey, line.key, { roleKey: event.target.value })}>
                  {plan.voices.map(voice => <option key={voice.key} value={voice.key}>{voice.name}</option>)}
                </select></label>
                <label>开始秒<input aria-label={`${line.key}开始秒`} type="number" min="0" max={clip.durationSeconds} step="0.1"
                  value={line.startSeconds} onChange={event => lineChange(clip.videoNodeKey, line.key, { startSeconds: Number(event.target.value) })} /></label>
                <label>结束秒<input aria-label={`${line.key}结束秒`} type="number" min="0" max={clip.durationSeconds} step="0.1"
                  value={line.endSeconds} onChange={event => lineChange(clip.videoNodeKey, line.key, { endSeconds: Number(event.target.value) })} /></label>
                <label>情绪<select value={line.emotion} onChange={event => lineChange(clip.videoNodeKey, line.key, { emotion: event.target.value })}>
                  {emotions.map(([value, label]) => <option key={value} value={value}>{label}</option>)}
                </select></label>
                <label><input type="checkbox" checked={line.telephone} onChange={event => lineChange(clip.videoNodeKey, line.key, { telephone: event.target.checked })} />电话滤波</label>
              </div>
              <label>台词<textarea aria-label={`${line.key}台词`} maxLength={4000} value={line.text}
                onChange={event => lineChange(clip.videoNodeKey, line.key, { text: event.target.value })} /></label>
              <label>复用原句<select value={line.sourceLineKey ?? ''} onChange={event => {
                const source = lines.find(item => item.line.key === event.target.value)?.line
                lineChange(clip.videoNodeKey, line.key, source ? {
                  sourceLineKey: source.key, text: source.text, roleKey: source.roleKey, emotion: source.emotion,
                } : { sourceLineKey: null })
              }}><option value="">独立生成</option>
                {lines.filter(item => item.line.key !== line.key).map(item => <option key={item.line.key} value={item.line.key}>
                  镜头{item.clip.shotNumber} · {item.line.text.slice(0, 40)}
                </option>)}
              </select></label>
              <button className="wf-button" onClick={() => edit({ ...plan, clips: plan.clips.map(item => item.videoNodeKey === clip.videoNodeKey
                ? { ...item, lines: item.lines.filter(value => value.key !== line.key) } : item) })}>删除这句对白</button>
            </div>)}
            <button className="wf-button" disabled={clip.lines.length >= 62 || plan.voices.length === 0} onClick={() => edit({
              ...plan, clips: plan.clips.map(item => item.videoNodeKey === clip.videoNodeKey ? { ...item, lines: [...item.lines, {
                key: `line-${crypto.randomUUID()}`, roleKey: plan.voices[0].key, text: '', startSeconds: 0,
                endSeconds: clip.durationSeconds, sourceLineKey: null, telephone: false, emotion: 'neutral',
              }] } : item),
            })}>添加对白</button>
            <label>环境音效提示<textarea maxLength={2800} value={clip.effectsPrompt} onChange={event => edit({
              ...plan, clips: plan.clips.map(item => item.videoNodeKey === clip.videoNodeKey ? { ...item, effectsPrompt: event.target.value } : item),
            })} /></label>
            <label>音效音量<input type="number" min="0" max="2" step="0.05" value={clip.effectsVolume} onChange={event => edit({
              ...plan, clips: plan.clips.map(item => item.videoNodeKey === clip.videoNodeKey ? { ...item, effectsVolume: Number(event.target.value) } : item),
            })} /></label>
          </fieldset>)}
          <fieldset disabled={editingDisabled}><legend>全片配乐</legend>
            <label>配乐描述<textarea maxLength={2000} value={plan.musicPrompt} onChange={event => edit({ ...plan, musicPrompt: event.target.value })} /></label>
            <label>配乐音量<input type="number" min="0" max="2" step="0.05" value={plan.musicVolume}
              onChange={event => edit({ ...plan, musicVolume: Number(event.target.value) })} /></label>
          </fieldset>
          <div className="wf-sound-row"><button className="wf-button" disabled={editingDisabled || plan.issues.length > 0} onClick={() => void save(false)}>保存声音计划</button>
            <button className="wf-button wf-button-primary" disabled={editingDisabled || selected.length === 0 || selected.length > 100 || plan.issues.length > 0}
              onClick={() => void save(true)}>保存并预览</button><span role="status">{notice}</span></div>
          {preview && <section className="wf-sound-preview"><h3>执行前确认</h3>
            <p>{preview.clipCount} 个镜头 · 对白 {preview.dialogueTaskCount} · 音效 {preview.effectTaskCount} · 配乐 {preview.musicTaskCount} · 复用 {preview.reusedTaskCount}</p>
            {preview.blockedReasons.map((item, index) => <p role="alert" key={index}>{item}</p>)}
            <p>确认后后台生成声音并合成，供应商生成可能产生费用。</p>
            <button className="wf-button wf-button-primary" disabled={disabled || !models?.configured || preview.blockedReasons.length > 0}
              onClick={() => void run(async current => {
                if (!requestRef.current) return
                setPendingSubmission(true)
                try {
                  sessionStorage.setItem(confirmationKey(workflowId), JSON.stringify({ request: requestRef.current, preview }))
                } catch {
                  setConfirmationDurable(false)
                  setNotice('浏览器无法保存确认标识，请保留此面板并沿用原确认操作核对提交结果')
                }
                const value = await client.create(workflowId, requestRef.current)
                if (!current()) return
                mergeExecution(value, current)
                try {
                  sessionStorage.removeItem(confirmationKey(workflowId))
                } catch {
                  // 会话存储不可用时仍保留当前页面的幂等确认流程。
                }
                setPendingSubmission(false)
                setPreview(null)
                requestRef.current = null
                setNotice('声音批次已创建')
              })}>一键生成声音并合成</button>
          </section>}
        </>}
        <h3>声音批次与试听</h3>
        {histories.length === 0 && <p>暂无声音批次。</p>}
        {histories.map(item => <section className="wf-sound-execution" key={item.id}>
          <h4>{item.createdAt} · {statuses[item.status] ?? item.status}</h4>
          <progress max={Math.max(1, item.tasks.length)} value={item.tasks.filter(task => task.status === 'SUCCEEDED').length} />
          <span> {item.tasks.filter(task => task.status === 'SUCCEEDED').length} / {item.tasks.length}</span>
          <p>{taskCounts(item)}</p>
          <button className="wf-button" disabled={disabled || (!pendingRetries[item.id]
            && (retryableTaskCount(item) === 0 || item.tasks.some(task => task.status === 'NEEDS_REVIEW')))}
            onClick={() => void retryAll(item)}>
            {pendingRetries[item.id] ? '确认重试排队结果' : `一键重试失败项（${retryableTaskCount(item)}）`}
          </button>
          {item.tasks.some(task => task.status === 'NEEDS_REVIEW') && <p>请先处理待核对任务，不能自动重新提交。</p>}
          {pendingRetries[item.id] && <p>重试排队结果待确认，再次点击将沿用原请求标识，不重复加入队列。</p>}
          {item.errorMessage && <p>{item.errorMessage}</p>}
          {soundContentUrl(item.resultUrl) && <><video controls preload="none" src={soundContentUrl(item.resultUrl)} />
            <a href={soundContentUrl(item.resultUrl)} download={`带声成片-${item.id}.mp4`}>下载带声成片</a></>}
          {item.tasks.map(task => <div className="wf-sound-task" key={task.id}>
            <strong>{({ DIALOGUE: '对白', EFFECT: '音效', MUSIC: '配乐', MIX: '镜头混音', FINAL: '最终成片' } as Record<string, string>)[task.type] ?? task.type}</strong>
            <span>{task.text} · {statuses[task.status] ?? task.status}{task.reused ? ' · 已复用' : ''}</span>
            {task.errorMessage && <p>{task.errorMessage}</p>}
            {task.status === 'SUCCEEDED' && soundContentUrl(task.resultUrl) && (['MIX', 'FINAL'].includes(task.type)
              ? <video controls preload="none" src={soundContentUrl(task.resultUrl)} />
              : <audio controls preload="none" src={soundContentUrl(task.resultUrl)} />)}
            {task.status === 'FAILED' && task.retryable === true && <button className="wf-button"
              disabled={disabled || Boolean(pendingRetries[item.id])} onClick={() => void run(async current => {
              mergeExecution(await client.retry(item.id, task.id), current)
            })}>重试失败项</button>}
          </div>)}
        </section>)}
      </section>
    </div>
  )
}
