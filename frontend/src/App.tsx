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
} from "./api";

const emptyDraft = (): ShotInput => ({
  shotNumber: 1,
  visualDescription: "",
  videoPrompt: "",
  durationSeconds: 5,
});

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
  const [projects, setProjects] = useState<Project[]>([]);
  const [projectId, setProjectId] = useState("");
  const [scripts, setScripts] = useState<Script[]>([]);
  const [scriptId, setScriptId] = useState("");
  const [script, setScript] = useState<Script | null>(null);
  const [shots, setShots] = useState<Shot[]>([]);
  const [drafts, setDrafts] = useState<ShotInput[]>([]);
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
    refreshScripts().catch(() => setError("加载剧本失败"));
  }, [refreshScripts]);
  useEffect(() => {
    setDrafts([]);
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
      setMessage(
        `已生成 ${result.length} 条可编辑分镜草稿，请检查后逐条保存。`,
      );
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

  const createVideo = (shotId: string, assetId?: string) =>
    run(async () => {
      if (!window.confirm("视频生成可能产生费用。确认提交该镜头至 Replicate？"))
        return;
      await api.createVideoTask(shotId, assetId);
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
                  <button
                    className="button secondary"
                    onClick={createScript}
                    disabled={busy}
                  >
                    ＋ 新建剧本
                  </button>
                </div>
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
                      <button
                        className="button secondary"
                        onClick={() =>
                          setDrafts((current) => [
                            ...current,
                            {
                              ...emptyDraft(),
                              shotNumber: shots.length + current.length + 1,
                            },
                          ])
                        }
                        disabled={busy}
                      >
                        ＋ 手动添加
                      </button>
                    </div>
                    {drafts.length > 0 && (
                      <div className="draft-area">
                        <div className="subhead">
                          待确认草稿 <span>{drafts.length}</span>
                        </div>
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
                            onSave={() => saveDraft(draft, index)}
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
                          onGenerate={(assetId) =>
                            createVideo(shot.id, assetId)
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
  onSave: () => void;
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
      <button
        className="button secondary"
        onClick={onSave}
        disabled={
          busy || !value.visualDescription.trim() || !value.videoPrompt.trim()
        }
      >
        {label}
      </button>
    </div>
  );
}

function ShotCard({
  shot,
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
  assets: Asset[];
  tasks: VideoTask[];
  selectedVideo?: string;
  onSelectVideo: (id: string) => void;
  onChange: (shot: Shot) => void;
  onSave: () => void;
  onUpload: (file?: File) => void;
  onGenerate: (assetId?: string) => void;
  busy: boolean;
}) {
  const [assetId, setAssetId] = useState("");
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
      {assets.length > 0 && (
        <div className="asset-picker">
          <select
            value={assetId}
            onChange={(event) => setAssetId(event.target.value)}
          >
            <option value="">不使用参考图</option>
            {assets.map((asset) => (
              <option key={asset.id} value={asset.id}>
                {asset.name}
              </option>
            ))}
          </select>
          {assetId && (
            <img src={`/api/assets/${assetId}/content`} alt="所选参考图" />
          )}
        </div>
      )}
      <div className="task-area">
        <div className="subhead">视频生成</div>
        <button
          className="button primary small"
          onClick={() => onGenerate(assetId || undefined)}
          disabled={busy}
        >
          生成此镜头 ↗
        </button>
        {tasks.map((task) => (
          <div className="task-row" key={task.id}>
            <span className={`status ${task.status.toLowerCase()}`}>
              {statusLabel(task.status)}
            </span>
            <small>{task.errorMessage || task.id.slice(0, 8)}</small>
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
