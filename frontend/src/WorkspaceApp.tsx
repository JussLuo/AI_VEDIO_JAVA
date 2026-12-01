import { Suspense, lazy, useEffect, useState } from 'react'
import WorkflowWorkbench from './workflow/WorkflowWorkbench'
import './workflow/workflow.css'

type WorkspaceMode = 'workflow' | 'script'
const ScriptWorkbench = lazy(() => import('./App'))

function currentMode(): WorkspaceMode {
  if (typeof window === 'undefined') {
    return 'workflow'
  }
  return new URL(window.location.href).searchParams.get('mode') === 'script' ? 'script' : 'workflow'
}

/** 两种工作台共享入口；切换时保留已打开的本地创作状态。 */
export default function WorkspaceApp() {
  const [mode, setMode] = useState<WorkspaceMode>(currentMode)
  const [scriptOpened, setScriptOpened] = useState(mode === 'script')

  useEffect(() => {
    const restore = () => {
      const next = currentMode()
      setMode(next)
      if (next === 'script') {
        setScriptOpened(true)
      }
    }
    window.addEventListener('popstate', restore)
    return () => window.removeEventListener('popstate', restore)
  }, [])

  const selectMode = (next: WorkspaceMode) => {
    setMode(next)
    if (next === 'script') {
      setScriptOpened(true)
    }
    const url = new URL(window.location.href)
    url.searchParams.set('mode', next)
    window.history.replaceState(null, '', url)
  }

  return (
    <div className="wf-app-shell">
      <header className="wf-app-header">
        <a className="wf-app-brand" href="?mode=workflow" aria-label="镜序 AI 漫剧工作台">
          <span aria-hidden="true">▶</span>
          <strong>镜序</strong>
          <small>AI 漫剧工作台</small>
        </a>
        <nav className="wf-mode-tabs" aria-label="工作台模式" role="tablist">
          <button
            role="tab"
            aria-selected={mode === 'workflow'}
            aria-controls="wf-workflow-pane"
            className={mode === 'workflow' ? 'wf-tab-active' : ''}
            onClick={() => selectMode('workflow')}
          >
            <span aria-hidden="true">⌘</span>
            节点工作流
          </button>
          <button
            role="tab"
            aria-selected={mode === 'script'}
            aria-controls="wf-script-pane"
            className={mode === 'script' ? 'wf-tab-active' : ''}
            onClick={() => selectMode('script')}
          >
            <span aria-hidden="true">☷</span>
            剧本工作台
          </button>
        </nav>
        <div className="wf-app-presence">
          <span className="wf-live-dot" />
          创作工作台
          <span className="wf-avatar" aria-hidden="true">镜</span>
        </div>
      </header>
      <div id="wf-workflow-pane" className="wf-mode-pane" role="tabpanel" hidden={mode !== 'workflow'}>
        <WorkflowWorkbench />
      </div>
      <div id="wf-script-pane" className="wf-mode-pane wf-legacy-pane" role="tabpanel" hidden={mode !== 'script'}>
        {scriptOpened && (
          <Suspense fallback={<p className="wf-legacy-loading">正在打开剧本工作台…</p>}>
            <ScriptWorkbench />
          </Suspense>
        )}
      </div>
    </div>
  )
}
