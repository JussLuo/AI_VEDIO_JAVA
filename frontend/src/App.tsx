import { useCallback, useEffect, useState } from "react";
import {
  api,
  type Asset,
  type Project,
  type RenderTask,
  type Script,
  type Shot,
  type ShotInput,
  type VideoTask,
  type VideoParameters,
} from "./api";
import { parseScriptMarkdown, parseShotsMarkdown } from "./markdown";
import {
  DEFAULT_VIDEO_MODEL, VIDEO_MODELS, nearestVideoDuration, normalizeVideoConfig, videoModelLabel, videoParameterOptions,
  videoResolutionLabel, type VideoModelConfiguration,
} from './video-models';
import { useVideoModels } from './use-video-models';

const emptyDraft = (): ShotInput => ({
  shotNumber: 1,
  visualDescription: "",
  videoPrompt: "",
  durationSeconds: 5,
});

const shotTemplate = `## 镜头 1
画面描述：雨夜的街道，主角走入画面。
视频提示词：电影感中景，镜头缓慢推近。
时长：5秒

## 镜头 2
画面描述：主角停下脚步，抬头看向远处。
视频提示词：人物面部特写，柔和侧光。
时长：5秒
`;

function statusLabel(status: string) {
  return (
    (
      {
        QUEUED: "排队中",
        PROCESSING: "生成中",
        SUBMITTING: "提交中",
        RENDERING: "合成中",
        SUCCEEDED: "已完成",
        FAILED: "失败",
      } as Record<string, string>
    )[status] || status
  );
}

export default function App() {
  const videoCatalog = useVideoModels();
  const [projects, setProjects] = useState<Project[]>([]);
  const [projectId, setProjectId] = useState("");
  const [scripts, setScripts] = useState<Script[]>([]);
  const [scriptId, setScriptId] = useState("");
  const [script, setScript] = useState<Script | null>(null);
  const [shots, setShots] = useState<Shot[]>([]);
  const [drafts, setDrafts] = useState<ShotInput[]>([]);
  const [scriptImport, setScriptImport] = useState<{ title: string; content: string } | null>(null);
  const [importedShots, setImportedShots] = useState(false);
  const [assets, setAssets] = useState<Asset[]>([]);
  const [videoTasks, setVideoTasks] = useState<Record<string, VideoTask[]>>({});
  const [selectedVideos, setSelectedVideos] = useState<Record<string, string>>(
    {},
  );
  const [renders, setRenders] = useState<RenderTask[]>([]);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState("");
  const [error, setError] = useState("");

  const run = async (action: () => Promise<void>) => {
    setBusy(true);
    setError("");
    setMessage("");
    try {
      await action();
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : "操作失败");
    } finally {
      setBusy(false);
    }
  };

  const refreshProjects = useCallback(
    async () => setProjects(await api.listProjects()),
    [],
  );
  const refreshScripts = useCallback(async () => {
    if (projectId) setScripts(await api.listScripts(projectId));
  }, [projectId]);
  const refreshWorkspace = useCallback(async () => {
    if (!scriptId || !projectId) return;
    const [nextShots, nextAssets, nextRenders] = await Promise.all([
      api.listShots(scriptId),
      api.listAssets(projectId),
      api.listRenders(scriptId),
    ]);
    const entries = await Promise.all(
      nextShots.map(
        async (shot) => [shot.id, await api.listVideoTasks(shot.id)] as const,
      ),
    );
    setShots(nextShots);
    setAssets(nextAssets);
    setRenders(nextRenders);
    setVideoTasks(Object.fromEntries(entries));
  }, [projectId, scriptId]);
  const refreshTaskStates = useCallback(async () => {
    if (!scriptId) return;
    const [nextShots, nextRenders] = await Promise.all([
      api.listShots(scriptId),
      api.listRenders(scriptId),
    ]);
    const entries = await Promise.all(
      nextShots.map(
        async (shot) => [shot.id, await api.listVideoTasks(shot.id)] as const,
      ),
    );
    setRenders(nextRenders);
    setVideoTasks(Object.fromEntries(entries));
  }, [scriptId]);

  useEffect(() => {
    refreshProjects().catch(() => setError("无法连接后端，请检查服务是否启动"));
  }, [refreshProjects]);
  useEffect(() => {
    setScripts([]);
    setScriptId("");
    setScript(null);
    setScriptImport(null);
    refreshScripts().catch(() => setError("加载剧本失败"));
  }, [refreshScripts]);
  useEffect(() => {
    setDrafts([]);
    setImportedShots(false);
    setShots([]);
    setVideoTasks({});
    setSelectedVideos({});
    if (scriptId) refreshWorkspace().catch(() => setError("加载工作台失败"));
  }, [scriptId, refreshWorkspace]);
  useEffect(() => {
    if (!scriptId) return;
    const interval = window.setInterval(() => {
      refreshTaskStates().catch(() => setError("刷新任务状态失败"));
    }, 10000);
    return () => window.clearInterval(interval);
  }, [scriptId, refreshTaskStates]);

  const createProject = () =>
    run(async () => {
      const name = window.prompt("项目名称")?.trim();
      if (!name) return;
      const created = await api.createProject(name);
      await refreshProjects();
      setProjectId(created.id);
    });

  const createScript = () =>
    run(async () => {
      const title = window.prompt("剧本标题")?.trim();
      if (!title || !projectId) return;
      const created = await api.createScript(
        projectId,
        title,
        "请在这里写下剧本。",
      );
      await refreshScripts();
      setScript(created);
      setScriptId(created.id);
    });

  const previewScriptFile = (file?: File) =>
    run(async () => {
      if (!file) return;
      if (!file.name.toLowerCase().endsWith('.md') || file.size > 1024 * 1024) {
        throw new Error('请选择不超过 1 MiB 的 .md 剧本文件');
      }
      setScriptImport(parseScriptMarkdown(file.name, await file.text()));
    });

  const importScript = () =>
    run(async () => {
      if (!projectId || !scriptImport) return;
      const created = await api.createScript(projectId, scriptImport.title, scriptImport.content);
      setScriptImport(null);
      await refreshScripts();
      setScript(created);
      setScriptId(created.id);
      setMessage('剧本已导入');
    });

  const saveScript = () =>
    run(async () => {
      if (!script) return;
      const saved = await api.updateScript(script);
      setScript(saved);
      setMessage("剧本已保存");
      await refreshScripts();
    });

  const generateDrafts = () =>
    run(async () => {
      if (!scriptId) return;
      const result = await api.generateDrafts(scriptId);
      setDrafts(result);
      setImportedShots(false);
      setMessage(
        `已生成 ${result.length} 条可编辑分镜草稿，请检查后逐条保存。`,
      );
    });

  const previewShotFile = (file?: File) =>
    run(async () => {
      if (!file) return;
      if (!file.name.toLowerCase().endsWith('.md') || file.size > 1024 * 1024) {
        throw new Error('请选择不超过 1 MiB 的 .md 分镜文件');
      }
      setDrafts(parseShotsMarkdown(await file.text()));
      setImportedShots(true);
      setMessage('分镜已解析，请预览并确认');
    });

  const importShots = () =>
    run(async () => {
      if (!scriptId || !drafts.length) return;
      const numbers = drafts.map((shot) => shot.shotNumber);
      if (new Set(numbers).size !== numbers.length
        || numbers.some((number) => shots.some((shot) => shot.shotNumber === number))) {
        throw new Error('镜头序号重复或与已有分镜冲突，请在预览中修改');
      }
      if (drafts.some((shot) => !shot.visualDescription.trim() || !shot.videoPrompt.trim()
        || shot.durationSeconds < 1 || shot.durationSeconds > 60)) {
        throw new Error('请填写画面描述、提示词和 1 到 60 秒的时长');
      }
      await api.createShots(scriptId, drafts);
      setDrafts([]);
      setImportedShots(false);
      await refreshWorkspace();
      setMessage('分镜已批量导入');
    });

  const saveDraft = (draft: ShotInput, index: number) =>
    run(async () => {
      if (!scriptId) return;
      await api.createShot(scriptId, draft);
      setDrafts((current) =>
        current.filter((_, itemIndex) => itemIndex !== index),
      );
      await refreshWorkspace();
      setMessage("分镜已保存");
    });

  const saveShot = (shot: Shot) =>
    run(async () => {
      await api.updateShot(shot);
      await refreshWorkspace();
      setMessage("分镜已更新");
    });

  const uploadImage = (shotId: string, file?: File) =>
    run(async () => {
      if (!file || !projectId) return;
      if (file.size > 1024 * 1024) {
        setError("参考图不能超过 1 MiB");
        return;
      }
      await api.uploadImage(projectId, shotId, file);
      await refreshWorkspace();
      setMessage("参考图已上传");
    });

  const createVideo = (shotId: string, parameters: VideoParameters) =>
    run(async () => {
      const definition = videoParameterOptions(parameters.model);
      if (!window.confirm(
        `将调用 ${definition.label}（${videoResolutionLabel(parameters.resolution)}、${parameters.durationSeconds} 秒）。${definition.provider === 'runninghub' ? 'RunningHub' : 'Replicate'} 按用量计费，确认提交？`,
      ))
        return;
      await api.createVideoTask(shotId, parameters);
      await refreshWorkspace();
      setMessage("视频任务已加入队列");
    });

  const createRender = () =>
    run(async () => {
      if (!scriptId) return;
      const ids = shots.map(
        (shot) =>
          selectedVideos[shot.id] ||
          videoTasks[shot.id]?.find((task) => task.status === "SUCCEEDED")?.id,
      );
      if (ids.some((id) => !id)) {
        setError("每个分镜都需要选择一个已完成的视频");
        return;
      }
      await api.createRender(scriptId, ids as string[]);
      await refreshWorkspace();
      setMessage("合成任务已加入队列");
    });

  return (
    <div className="shell">
      <aside className="sidebar">
        <div className="brand">
          <span className="brand-mark">▶</span>
          <div>
            <strong>镜序</strong>
            <small>AI 漫剧工作台</small>
          </div>
        </div>
        <div className="side-heading">
          <span>我的项目</span>
          <button
            className="icon-button"
            onClick={createProject}
            disabled={busy}
            title="新建项目"
          >
            ＋
          </button>
        </div>
        <div className="project-list">
          {projects.map((project) => (
            <button
              key={project.id}
              className={`project-item ${projectId === project.id ? "active" : ""}`}
              onClick={() => setProjectId(project.id)}
            >
              <span className="project-icon">▦</span>
              <span>{project.name}</span>
              <span className="chevron">›</span>
            </button>
          ))}
          {!projects.length && (
            <p className="empty-side">创建项目，开始你的第一部作品。</p>
          )}
        </div>
        <div className="sidebar-foot">
          <span className="online-dot" /> 本地工作台{" "}
          <span className="version">v0.1</span>
        </div>
      </aside>

      <main className="main">
        <header className="topbar">
          <div className="crumb">
            工作台 <span>/</span>{" "}
            {projects.find((project) => project.id === projectId)?.name ||
              "选择项目"}
          </div>
          <div className="top-tag">本地创作环境</div>
        </header>
        <div className="content">
          <div className="hero">
            <div>
              <div className="eyebrow">WORKSPACE / 创作流程</div>
              <h1>把故事，变成镜头。</h1>
              <p>从剧本到分镜、参考素材、逐镜头视频，最后合成为完整作品。</p>
            </div>
            <div className="hero-symbol">◈</div>
          </div>
          <div className="flow">
            <span className="current">01 剧本</span>
            <i /> <span>02 分镜</span>
            <i /> <span>03 素材</span>
            <i /> <span>04 视频</span>
            <i /> <span>05 合成</span>
          </div>
          {error && (
            <div className="notice error" role="alert">
              {error}
            </div>
          )}
          {message && (
            <div className="notice success" role="status">
              {message}
            </div>
          )}

          {projectId ? (
            <>
              <section className="section">
                <div className="section-head">
                  <div>
                    <span className="section-index">01</span>
                    <h2>剧本</h2>
                    <p>选择一个剧本，或从空白开始。</p>
                  </div>
                  <div className="head-actions">
                    <label className="button secondary file-button">
                      导入 .md
                      <input type="file" accept=".md,text/markdown" disabled={busy}
                        onChange={(event) => {
                          previewScriptFile(event.target.files?.[0]);
                          event.target.value = '';
                        }} />
                    </label>
                    <button className="button secondary" onClick={createScript} disabled={busy}>
                      ＋ 新建剧本
                    </button>
                  </div>
                </div>
                {scriptImport && (
                  <div className="import-preview">
                    <div className="subhead">剧本导入预览</div>
                    <label>标题<input value={scriptImport.title}
                      onChange={(event) => setScriptImport({ ...scriptImport, title: event.target.value })} /></label>
                    <label>正文<textarea rows={7} value={scriptImport.content}
                      onChange={(event) => setScriptImport({ ...scriptImport, content: event.target.value })} /></label>
                    <div className="actions">
                      <button className="button primary"
                        disabled={busy || !scriptImport.title.trim() || !scriptImport.content.trim()}
                        onClick={importScript}>确认创建剧本</button>
                      <button className="button ghost" onClick={() => setScriptImport(null)}>取消</button>
                    </div>
                  </div>
                )}
                <div className="script-layout">
                  <div className="script-list">
                    {scripts.map((item) => (
                      <button
                        key={item.id}
                        className={`script-tab ${scriptId === item.id ? "active" : ""}`}
                        onClick={() => {
                          setScript(item);
                          setScriptId(item.id);
                        }}
                      >
                        <span>▤</span>
                        <strong>{item.title}</strong>
                        <small>{item.status}</small>
                      </button>
                    ))}
                    {!scripts.length && (
                      <div className="empty-card">还没有剧本</div>
                    )}
                  </div>
                  <div className="editor-card">
                    {script ? (
                      <>
                        <label>
                          剧本标题
                          <input
                            value={script.title}
                            onChange={(event) =>
                              setScript({
                                ...script,
                                title: event.target.value,
                              })
                            }
                          />
                        </label>
                        <label>
                          剧本正文
                          <textarea
                            rows={10}
                            value={script.content}
                            onChange={(event) =>
                              setScript({
                                ...script,
                                content: event.target.value,
                              })
                            }
                            placeholder="从一个场景开始写起…"
                          />
                        </label>
                        <div className="actions">
                          <button
                            className="button primary"
                            onClick={saveScript}
                            disabled={
                              busy ||
                              !script.title.trim() ||
                              !script.content.trim()
                            }
                          >
                            保存剧本
                          </button>
                          <button
                            className="button ghost"
                            onClick={generateDrafts}
                            disabled={busy}
                          >
                            AI 拆分分镜 →
                          </button>
                        </div>
                      </>
                    ) : (
                      <div className="editor-placeholder">
                        <span>✦</span>
                        <p>选择剧本开始创作</p>
                      </div>
                    )}
                  </div>
                </div>
              </section>

              {script && (
                <>
                  <section className="section">
                    <div className="section-head">
                      <div>
                        <span className="section-index">02</span>
                        <h2>分镜</h2>
                        <p>先审阅 AI 草稿，再保存为正式分镜。</p>
                      </div>
                      <div className="head-actions">
                        <label className="button secondary file-button">
                          导入 .md
                          <input type="file" accept=".md,text/markdown" disabled={busy}
                            onChange={(event) => {
                              previewShotFile(event.target.files?.[0]);
                              event.target.value = '';
                            }} />
                        </label>
                        <button className="button secondary"
                          onClick={() => setDrafts((current) => [
                            ...current,
                            { ...emptyDraft(), shotNumber: shots.length + current.length + 1 },
                          ])} disabled={busy}>
                          ＋ 手动添加
                        </button>
                      </div>
                    </div>
                    <p className="format-hint">
                      导入格式：## 镜头 1 · 画面描述：… · 视频提示词：… · 时长：5秒
                      {' · '}
                      <a href={`data:text/markdown;charset=utf-8,${encodeURIComponent(shotTemplate)}`}
                        download="分镜导入模板.md">下载模板</a>
                    </p>
                    {drafts.length > 0 && (
                      <div className="draft-area">
                        <div className="subhead">
                          {importedShots ? '导入预览' : '待确认草稿'} <span>{drafts.length}</span>
                        </div>
                        {importedShots && (
                          <div className="actions">
                            <button className="button primary" disabled={busy}
                              onClick={importShots}>确认批量保存</button>
                            <button className="button ghost" onClick={() => {
                              setDrafts([]);
                              setImportedShots(false);
                            }}>取消导入</button>
                          </div>
                        )}
                        {drafts.map((draft, index) => (
                          <ShotEditor
                            key={`draft-${index}`}
                            value={draft}
                            onChange={(value) =>
                              setDrafts((current) =>
                                current.map((item, itemIndex) =>
                                  itemIndex === index ? value : item,
                                ),
                              )
                            }
                            onSave={importedShots ? undefined : () => saveDraft(draft, index)}
                            busy={busy}
                            label="保存分镜"
                          />
                        ))}
                      </div>
                    )}
                    <div className="shot-grid">
                      {shots.map((shot) => (
                        <ShotCard
                          key={shot.id}
                          shot={shot}
                          videoModels={videoCatalog.models}
                          videoModelsError={videoCatalog.error}
                          videoModelsLoading={videoCatalog.loading}
                          assets={assets.filter(
                            (asset) => asset.shotId === shot.id,
                          )}
                          tasks={videoTasks[shot.id] || []}
                          selectedVideo={selectedVideos[shot.id]}
                          onSelectVideo={(id) =>
                            setSelectedVideos((current) => ({
                              ...current,
                              [shot.id]: id,
                            }))
                          }
                          onChange={(updated) =>
                            setShots((current) =>
                              current.map((item) =>
                                item.id === shot.id ? updated : item,
                              ),
                            )
                          }
                          onSave={() => saveShot(shot)}
                          onUpload={(file) => uploadImage(shot.id, file)}
                          onGenerate={(parameters) =>
                            createVideo(shot.id, parameters)
                          }
                          busy={busy}
                        />
                      ))}
                      {!shots.length && !drafts.length && (
                        <div className="empty-card wide">
                          还没有分镜。点击“AI 拆分分镜”或手动添加。
                        </div>
                      )}
                    </div>
                  </section>
                  <section className="section final-section">
                    <div className="section-head">
                      <div>
                        <span className="section-index">05</span>
                        <h2>成片合成</h2>
                        <p>按分镜顺序硬切合成，保留片段原声。</p>
                      </div>
                      <button
                        className="button primary"
                        onClick={createRender}
                        disabled={busy || !shots.length}
                      >
                        开始合成 →
                      </button>
                    </div>
                    <div className="render-list">
                      {renders.map((render) => (
                        <div className="render-item" key={render.id}>
                          <div>
                            <strong>成片 {render.id.slice(0, 8)}</strong>
                            <small>
                              {render.errorMessage || "按镜头顺序合成"}
                            </small>
                          </div>
                          <span
                            className={`status ${render.status.toLowerCase()}`}
                          >
                            {statusLabel(render.status)}
                          </span>
                          {render.status === "SUCCEEDED" && (
                            <a
                              className="text-link"
                              href={`/api/renders/${render.id}/content`}
                              download
                            >
                              下载 MP4 ↗
                            </a>
                          )}
                        </div>
                      ))}
                      {!renders.length && (
                        <div className="empty-card">
                          完成所有镜头后，在这里创建成片。
                        </div>
                      )}
                    </div>
                  </section>
                </>
              )}
            </>
          ) : (
            <div className="welcome-card">
              <span>◇</span>
              <h2>从一个项目开始</h2>
              <p>创建项目，开始组织你的故事与镜头。</p>
              <button className="button primary" onClick={createProject}>
                新建项目 →
              </button>
            </div>
          )}
        </div>
      </main>
    </div>
  );
}

function ShotEditor({
  value,
  onChange,
  onSave,
  busy,
  label,
}: {
  value: ShotInput;
  onChange: (value: ShotInput) => void;
  onSave?: () => void;
  busy: boolean;
  label: string;
}) {
  return (
    <div className="shot-editor">
      <div className="shot-title">
        <span>镜头 {String(value.shotNumber).padStart(2, "0")}</span>
        <label>
          序号
          <input
            type="number"
            min="1"
            value={value.shotNumber}
            onChange={(event) =>
              onChange({ ...value, shotNumber: Number(event.target.value) })
            }
          />
        </label>
        <label>
          时长
          <input
            type="number"
            min="1"
            max="60"
            value={value.durationSeconds}
            onChange={(event) =>
              onChange({
                ...value,
                durationSeconds: Number(event.target.value),
              })
            }
          />{" "}
          秒
        </label>
      </div>
      <label>
        画面描述
        <textarea
          rows={2}
          value={value.visualDescription}
          onChange={(event) =>
            onChange({ ...value, visualDescription: event.target.value })
          }
        />
      </label>
      <label>
        视频提示词
        <textarea
          rows={2}
          value={value.videoPrompt}
          onChange={(event) =>
            onChange({ ...value, videoPrompt: event.target.value })
          }
        />
      </label>
      {onSave && (
        <button
          className="button secondary"
          onClick={onSave}
          disabled={busy || !value.visualDescription.trim() || !value.videoPrompt.trim()}
        >
          {label}
        </button>
      )}
    </div>
  );
}

function ShotCard({
  shot,
  videoModels,
  videoModelsError,
  videoModelsLoading,
  assets,
  tasks,
  selectedVideo,
  onSelectVideo,
  onChange,
  onSave,
  onUpload,
  onGenerate,
  busy,
}: {
  shot: Shot;
  videoModels: VideoModelConfiguration[] | null;
  videoModelsError: string | null;
  videoModelsLoading: boolean;
  assets: Asset[];
  tasks: VideoTask[];
  selectedVideo?: string;
  onSelectVideo: (id: string) => void;
  onChange: (shot: Shot) => void;
  onSave: () => void;
  onUpload: (file?: File) => void;
  onGenerate: (parameters: VideoParameters) => void;
  busy: boolean;
}) {
  const [imageMode, setImageMode] = useState<'frames' | 'reference'>('frames');
  const defaultVideoOptions = videoParameterOptions(DEFAULT_VIDEO_MODEL);
  const [parameters, setParameters] = useState<VideoParameters>(() => ({
    model: DEFAULT_VIDEO_MODEL,
    prompt: shot.videoPrompt,
    durationSeconds: nearestVideoDuration(DEFAULT_VIDEO_MODEL, shot.durationSeconds),
    resolution: defaultVideoOptions.defaultResolution,
    aspectRatio: defaultVideoOptions.defaultAspectRatio,
    generateAudio: defaultVideoOptions.supportsAudioControl,
    seed: null,
    assetId: null,
    lastFrameAssetId: null,
    referenceAssetId: null,
  }));
  const options = videoParameterOptions(parameters.model);
  const metadata = videoModels?.find(item => item.model === parameters.model);
  const validDuration = Number.isSafeInteger(parameters.durationSeconds)
    && parameters.durationSeconds >= 1 && parameters.durationSeconds <= options.maxDuration
    && (!options.durations.length || options.durations.includes(parameters.durationSeconds));
  const successful = tasks.filter((task) => task.status === "SUCCEEDED");
  return (
    <article className="shot-card">
      <div className="card-top">
        <span className="shot-number">
          SHOT {String(shot.shotNumber).padStart(2, "0")}
        </span>
        <span className="duration">◷ {shot.durationSeconds}s</span>
      </div>
      <ShotEditor
        value={shot}
        onChange={(value) => onChange({ ...shot, ...value })}
        onSave={onSave}
        busy={busy}
        label="保存修改"
      />
      <div className="asset-row">
        <div className="subhead">参考素材</div>
        <label className="upload-button">
          ＋ 上传图片
          <input
            type="file"
            accept="image/png,image/jpeg,image/webp"
            onChange={(event) => {
              onUpload(event.target.files?.[0]);
              event.target.value = "";
            }}
            disabled={busy}
          />
        </label>
      </div>
      <div className="task-area">
        <div className="subhead">视频生成</div>
        <div className="video-settings">
          <label>模型
            <select value={parameters.model} onChange={(event) => {
              const model = event.target.value as VideoParameters['model'];
              const nextOptions = videoParameterOptions(model);
              setParameters(current => {
                const lastFrameAssetId = nextOptions.supportsLastFrame ? current.lastFrameAssetId : null;
                return {
                  ...current,
                  ...normalizeVideoConfig({ ...current, model }, !!lastFrameAssetId),
                  model, lastFrameAssetId, seed: nextOptions.supportsSeed ? current.seed : null,
                } as VideoParameters;
              });
            }}>
              {VIDEO_MODELS.map(model => <option key={model} value={model}>{videoModelLabel(model)}</option>)}
            </select>
          </label>
          <label>本次生成时长（秒）
            {options.durations.length ? <select value={parameters.durationSeconds}
              onChange={event => setParameters({ ...parameters, durationSeconds: Number(event.target.value) })}>
              {options.durations.map(duration => <option key={duration} value={duration}>{duration} 秒</option>)}
            </select> : <input type="number" min="1" max={options.maxDuration}
              value={parameters.durationSeconds} onChange={(event) => setParameters({
                ...parameters, durationSeconds: Number(event.target.value),
              })} />}
          </label>
          <label>分辨率
            <select value={parameters.resolution} onChange={(event) => setParameters({
              ...parameters, resolution: event.target.value,
            })}>
              {options.resolutions.map(resolution => <option key={resolution} value={resolution}>
                {videoResolutionLabel(resolution)}
              </option>)}
            </select>
          </label>
          <label>画幅比例
            <select value={parameters.aspectRatio} onChange={(event) => setParameters({
              ...parameters, aspectRatio: event.target.value,
            })} disabled={options.provider === 'runninghub'
              || parameters.model === 'seedance-2.5' && !!parameters.lastFrameAssetId}>
              {options.aspectRatios.map((ratio) => (
                <option key={ratio} value={ratio}>
                  {ratio === 'adaptive' ? options.provider === 'runninghub' ? '由首图或输出尺寸决定' : '跟随首帧' : ratio}
                </option>
              ))}
            </select>
          </label>
          {options.supportsSeed && <label>随机种子（可选）
            <input type="number" min="0" max="2147483647" value={parameters.seed ?? ''}
              onChange={(event) => setParameters({ ...parameters,
                seed: event.target.value ? Number(event.target.value) : null,
              })} />
          </label>}
          {options.supportsAudioControl && <label className="check-setting">
            <input type="checkbox" checked={parameters.generateAudio}
              onChange={(event) => setParameters({ ...parameters, generateAudio: event.target.checked })} />
            生成同步音频
          </label>}
          <label>图片使用方式
            <select value={imageMode} onChange={(event) => {
              const mode = event.target.value as 'frames' | 'reference';
              setImageMode(mode);
              setParameters((current) => ({ ...current, assetId: null,
                lastFrameAssetId: null, referenceAssetId: null }));
            }}>
              <option value="frames">首帧 / 尾帧</option>
              <option value="reference">参考图</option>
            </select>
          </label>
          {imageMode === 'frames' ? (
            <>
              <label>首帧图片
                <select value={parameters.assetId ?? ''} onChange={(event) => setParameters({
                  ...parameters, assetId: event.target.value || null,
                  lastFrameAssetId: event.target.value ? parameters.lastFrameAssetId : null,
                })}>
                  <option value="">不使用</option>
                  {assets.map((asset) => <option key={asset.id} value={asset.id}>{asset.name}</option>)}
                </select>
              </label>
              <label>尾帧图片
                <select value={parameters.lastFrameAssetId ?? ''} disabled={!parameters.assetId || !options.supportsLastFrame}
                  onChange={(event) => setParameters({ ...parameters,
                    lastFrameAssetId: event.target.value || null,
                    aspectRatio: event.target.value && parameters.model === 'seedance-2.5'
                      ? 'adaptive' : parameters.aspectRatio,
                  })}>
                  <option value="">不使用</option>
                  {assets.map((asset) => <option key={asset.id} value={asset.id}>{asset.name}</option>)}
                </select>
              </label>
            </>
          ) : (
            <label>参考图
              <select value={parameters.referenceAssetId ?? ''} onChange={(event) => setParameters({
                ...parameters, referenceAssetId: event.target.value || null,
              })}>
                <option value="">不使用</option>
                {assets.map((asset) => <option key={asset.id} value={asset.id}>{asset.name}</option>)}
              </select>
            </label>
          )}
        </div>
        {(parameters.assetId || parameters.lastFrameAssetId || parameters.referenceAssetId) && (
          <div className="selected-frames">
            {([
              ['首帧', parameters.assetId],
              ['尾帧', parameters.lastFrameAssetId],
              ['参考图', parameters.referenceAssetId],
            ] as const).filter((item) => item[1]).map(([label, id]) => (
              <div key={label}>
                <img src={`/api/assets/${id}/content`} alt={label} />
                <span>{label}</span>
              </div>
            ))}
          </div>
        )}
        <p className="cost-hint">
          {videoModelsLoading ? '正在读取模型配置…' : metadata
            ? metadata.configured ? `${options.provider === 'runninghub' ? 'RunningHub' : 'Replicate'}配置已填写`
              : metadata.configurationMessage : videoModelsError ?? '模型配置状态尚未读取'}
        </p>
        {options.outputHint && <p className="cost-hint">{options.outputHint}</p>}
        {!options.supportsAudioControl && <p className="cost-hint">接口未提供音频开关；视频原声以接口结果为准。</p>}
        {parameters.durationSeconds !== shot.durationSeconds && <p className="cost-hint">
          分镜设计 {shot.durationSeconds} 秒，本次生成 {parameters.durationSeconds} 秒，请核对节奏。
        </p>}
        <p className="cost-hint">提交前会再次确认；{options.provider === 'runninghub' ? 'RunningHub' : 'Replicate'}按所选模型与参数计费。</p>
        <button
          className="button primary small"
          onClick={() => onGenerate({ ...parameters, prompt: shot.videoPrompt.trim() })}
          disabled={busy || !validDuration || !shot.videoPrompt.trim()
            || shot.videoPrompt.trim().length < options.minPromptLength
            || shot.videoPrompt.trim().length > options.maxPromptLength
            || options.requiresImage && !parameters.assetId && !parameters.referenceAssetId
            || options.provider === 'runninghub' && metadata?.configured === false}
        >
          生成此镜头 ↗
        </button>
        {tasks.map((task) => (
          <div className="task-row" key={task.id}>
            <span className={`status ${task.status.toLowerCase()}`}>
              {statusLabel(task.status)}
            </span>
            <small>{task.errorMessage || `${videoModelLabel(task.model || 'seedance-2.0')} · ${task.id.slice(0, 8)}`}</small>
            {task.status === "SUCCEEDED" && (
              <a
                href={`/api/video-tasks/${task.id}/content`}
                target="_blank"
                rel="noreferrer"
              >
                预览 ↗
              </a>
            )}
          </div>
        ))}
        {successful.length > 0 && (
          <label className="select-video">
            合成使用
            <select
              value={selectedVideo || successful[0].id}
              onChange={(event) => onSelectVideo(event.target.value)}
            >
              {successful.map((task) => (
                <option key={task.id} value={task.id}>
                  {task.id.slice(0, 8)}
                </option>
              ))}
            </select>
          </label>
        )}
      </div>
    </article>
  );
}
