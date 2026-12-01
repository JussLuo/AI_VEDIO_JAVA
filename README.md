# AI 漫剧节点工作台

在画布中连接需求、人物、剧情、背景、美术、分镜、图片、视频和成片，先审查输入与执行预览，再确认生成任务。入口提供“节点工作流”和原有“剧本工作台”两种视图。

React/Vite 前端仅通过 HTTP REST API 调用 Spring Boot 后端。MySQL、模型鉴权、素材文件和 FFmpeg 均由后端管理，长时间任务在后台队列处理。当前 Java 项目独立实现，旧项目 `vedio2` 仅作参考。

## 环境与启动

| 项目 | 固定环境或要求 |
|---|---|
| Java | Java 21，`D:\SORT\JDK\OPENJDK21` |
| Maven | `D:\download\maven\apache-maven-3.9.4\bin\mvn.cmd` |
| Maven 本地仓库 | `D:\download\maven\apache-maven-3.9.4\self_repo` |
| 数据库 | 本机 MySQL，默认数据库 `vedio_java` |
| 前端 | 本轮 Node.js 22.20.0；画布依赖 `@xyflow/react` 12.12.1，测试依赖 Vitest 5.1.1 |
| 视频合成 | 可运行的 FFmpeg，可通过本机配置指定完整路径 |

Vitest 5.1.1 支持的 Node.js 范围为 `^22.12.0 || ^24.0.0 || >=26.0.0`。

在 MySQL 控制台创建数据库：

```sql
CREATE DATABASE IF NOT EXISTS vedio_java
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_unicode_ci;
```

数据库连接默认使用 `jdbc:mysql://localhost:3306/vedio_java`，用户名默认 `root`。本机配置统一在 `config/application-local.yml` 中补充连接密码和模型设置，也可使用 `DB_URL`、`DB_USERNAME`、`DB_PASSWORD` 环境变量。该文件被Git忽略，并从Maven资源中排除。

后端启动时执行 `src/main/resources/sql/schema.sql` 及配置列出的版本化迁移；基础脚本保持重复执行安全，不需要手工重建已有表。

在项目根目录的 PowerShell 中启动后端：

```powershell
$env:JAVA_HOME = 'D:\SORT\JDK\OPENJDK21'
& 'D:\download\maven\apache-maven-3.9.4\bin\mvn.cmd' `
    '-Dmaven.repo.local=D:\download\maven\apache-maven-3.9.4\self_repo' spring-boot:run
```

后端默认监听 `8080`，可通过 `SERVER_PORT` 调整。另开终端启动前端：

```powershell
Set-Location frontend
npm.cmd ci
npm.cmd run dev
```

打开 Vite 输出的本机网址，默认是 `http://127.0.0.1:5173`。开发代理默认把 `/api` 转发至 `http://127.0.0.1:8080`。后端使用其他地址或端口时，在运行前端的终端设置：

```powershell
$env:VEDIO_API_TARGET = 'http://127.0.0.1:8091'
npm.cmd run dev
```

## 本机模型配置

图片支持通过 `vedio.image-model.provider` 选择 `openai`、`replicate` 或 `relay`，未配置时保持Replicate。中转站使用独立的 `vedio.image-model.relay` 地址和Token配置。OpenAI官方 `gpt-image-2` 读取已有系统环境变量 `BANOPENAI_API_KEY`：

每个图片节点的“生成模型”下拉框可选择跟随默认、GPT-Image-2 或 Nano Banana Pro。选择会随 provider/model 保存到画布及导出文件中，执行时按该提供商冻结参数；不同节点可以使用不同模型。尚未配置的模型会标注并在执行预览中阻断，不影响已经配置的模型。只有 GPT-Image-2 配置时，保留本机默认 openai 即可。

后端启动入口从程序所在 Java 模块目录定位并加载统一的 `config/application-local.yml`，因此 IDEA 从上层工程目录运行也可以加载本机配置。用户显式指定的配置位置仍优先。生成到视频或成片时，选择“运行到所选节点”包含依赖，或先确认人物、场景参考图已成功。

```yaml
vedio:
  image-model:
    provider: openai
    openai:
      model: gpt-image-2
      base-url: https://api.openai.com/v1
      api-key: ${BANOPENAI_API_KEY:}
      quality: medium
      request-timeout-ms: 300000
```

这一段合入本机 `config/application-local.yml`。文件通过外部配置导入加载，不参与打包。环境变量新增或修改后，重新打开IDEA并重启后端，使进程继承系统环境；随后刷新前端。API Key和访问权限在对应服务平台管理。

无参考图时调用 Images 生成接口，有参考图时通过编辑接口上传原图。项目保留最多 14 张参考图、单图 20 MiB 的素材限制；OpenAI 参考图总量上限为 50 MiB。后端校验 Base64、真实图片类型与尺寸后托管，前端仅读取素材 URL。`jpg` 会转为官方 `jpeg`。

GPT-Image-2 的 1K 方形为 `1024×1024`，1K 的 16:9 为 `1536×864`，2K 的 16:9 为 `2048×1152`，4K 的 16:9 为 `3840×2160`。其他画幅按最长边及 16 像素单位计算。每边不超过 3840、长短边比不超过 3、总像素介于 655360 和 8294400；4K 方形等不合法组合在预览中阻断。第一版 OpenAI 使用明确画幅，`match_input_image` 需改选具体比例。quality 支持 low、medium、high、auto，本机默认 medium。

图片属性通过 `GET /api/image-models/current` 显示“配置已填写”和实际尺寸；这只表示本机设置完整，实际权限、额度和网络仍由请求结果判定。执行确认展示模型、提供商、像素和质量，这些值冻结到任务中。图片生成在独立后台执行器运行；提交结果不明确时标记待核对并停止自动重发。

视频继续读取 `vedio.video-model` 的 Replicate 设置，FFmpeg 配置仍由后端使用。OpenAI 图片密钥不会回退到视频鉴权。

选择 replicate 时，图片适配器使用 Nano Banana Pro 兼容协议：`prompt`、`image_input`、`resolution`、`aspect_ratio`、`output_format`，返回单张图片地址。默认模型为 `google/nano-banana-pro`，模型名称来自本机 `config/application-local.yml` 的 `vedio.image-model.model`，更换模型时需要保持相同输入、输出协议。

可在本机配置中增补以下设置；鉴权值只放本机文件或其引用的环境变量：

```yaml
vedio:
  image-model:
    model: google/nano-banana-pro
    # 图片专用鉴权可配置 api-token，未设置时沿用 video-model.api-token。
  video-model:
    api-token: ${REPLICATE_API_TOKEN:}
  image-tasks:
    download-timeout-ms: 300000
  ffmpeg-path: ${FFMPEG_PATH:ffmpeg}
```

图片专用 `vedio.image-model.api-token` 和 `base-url` 未配置时，回退至已有的 `vedio.video-model` 设置。图片模型支持 1K、2K、4K、jpg/png 以及最多 14 张参考图，不发送图片协议不存在的随机种子字段。图片下载总截止时间由 `vedio.image-tasks.download-timeout-ms` 控制，默认 `300000` 毫秒，允许范围为 `100`～`900000` 毫秒；该值控制下载过程，不是模型生成时长。

视频节点支持 Seedance 2.0 和 2.5。2.0 最长 15 秒，2.5 最长 30 秒且支持 480p/720p，其他参数及首尾帧约束以执行预览和后端校验为准。首尾帧输入与参考图模式互斥。后端将图片引用派生为不超过 1 MiB 的可用副本，保留上传原图；没有 WebP 解码器时明确不支持 WebP 引用预处理，请先转为 PNG/JPEG。

成片当前统一输出 `854 × 480`、24 帧/秒，按分镜顺序合成并处理音频。这一规格与生成视频节点选择的模型分辨率分别显示。

源码、浏览器、工作流文件和日志中均不得放入模型密钥。执行预览展示模型、计费节点数量、解析后的参数和完整提示词，实际费用由模型平台计费。

## RunningHub 视频模型

视频下拉框新增万相2.2、海螺2.3 Fast、可灵2.5 Turbo标准/专业，两种工作台入口都可选择。

新建视频节点和新视频任务默认可灵2.5 Turbo专业版（`rh-kling2.5-pro`），通过RunningHub执行。默认5秒，支持5／10秒；分辨率为接口默认，画幅由首图决定，必须连接首帧或单张参考图片，不发送未支持的音频控制与随机种子。离散型号的缺省生成时长按档位选择，分镜设计时长保留。

已经明确指定其他型号的节点、导入文件和历史成果保持原值。历史任务缺少型号时仍按原Seedance2.0路径处理，不因新默认改投其他平台。更新后需重启后端并刷新前端加载代码。
这些选项调用RunningHub模型API，统一使用**企业级-共享API Key**。
模型API的消费级会员Key和独占Key不适用；Key类型以RunningHub公开文档为准。

将 [config/application-runninghub.example.yml](config/application-runninghub.example.yml)
中的runninghub子节点合入本机 `config/application-local.yml`，或在后端进程环境设置RUNNINGHUB_API_KEY。
Key只留在本机配置或环境变量；模型目录接口仅返回能力与配置状态，不返回密钥。
本机配置改变后重启后端，刷新前端读取配置状态。“配置已填写”表示本机值存在，实际调用权限和余额由平台确认。

万相2.2按当前OpenAPI枚举支持5/8秒、按输出尺寸编码；文档介绍和示例默认值存在不一致，
Token配齐后请先确认生成一个最小样片，核对实际时长。海螺Fast为6/10秒，可灵为5/10秒。
界面按模型展示实际参数，不会把不支持的音频开关、随机种子或分辨率发送到RunningHub。
图片先通过后端上传，使用平台返回的download_url；链接约一天有效，不用fileName拼接外链。
任务创建和查询分别使用模型路径及统一/openapi/v2/query，历史任务按保存的模型分流。

当前分镜设计时长与这些固定生成档位不一定一致，界面与执行预览展示两者差异。
切换生成模型不改写分镜正文或设计时长；较长提示词需要精简，不会被静默裁剪。
这些接口未提供原生音频生成开关，实际视频原声以接口结果为准；本次不增加独立配音功能。
创建任务不会自动重发；提交结果不明确时先核对RunningHub任务与账单，再决定重试。

接口来源与映射见本机docs/integrations/runninghub/接入方案.md。
本次使用本地HTTP模拟验证请求、上传与查询；没有运行真实收费生成。

## 画布操作

1. 新建项目与工作流，或导入“雨后送信”原创示例。示例包含 14 个节点、28 条连线，仅保存创作数据。
2. 从左侧节点库点击新增，或拖入画布；选择节点后在右侧编辑正文、分镜字段及模型参数。
3. 按端口连接上下文、图片与视频输入。文字节点输出 `context`，图片输出 `image`，视频输出 `video`；视频的首帧、尾帧和参考图端口分别标识。非法类型、自连、重复连线和循环会被拒绝。
4. 点击“保存”持久化节点、连线与视口。页面地址包含项目和工作流标识，重新打开可恢复画布。存在本地草稿且服务器已有新版本时，会保留草稿并提示显式加载最新版。
5. “导入”读取 UTF-8 JSON，经后端按稳定节点、连线标识合并。匹配节点保留原位置，未涉及的节点和连线保留；“导出”提供创作 JSON 或 Markdown。
6. 选择图片、视频或成片节点，点击“执行节点”或“运行到此”查看预览。前者要求输入结果可用，后者包括需要执行的祖先生成节点。核对完整提示词、输入、参数和计费数量后，点击“确认执行”。
7. 任务面板显示排队、运行、成功、失败、待核对及历史结果。图片、视频和成片通过后端托管地址预览，成片可下载。

成功且未失效的结果可以复用。标题、正文、参数或输入关系的创作修改，会将有关节点及下游标为“需更新”；仅拖动位置不会使结果失效。旧任务及结果保留在历史中，历史预览不会替代当前版本的创作确认。文字节点用于传递已审查的资料，执行队列不会重新策划文字内容。

## Codex 与工作台交接

把制作需求发在当前 Codex 对话中，由 Codex 规划可审查的节点图，再通过本机脚本交给画布。典型流程是：

1. 给出人物、剧情、美术、镜头数量、时长及需要保留的现有素材。
2. 更新已有工作流时，先 `GET /api/workflows/{id}` 读取完整图与 `revision`，在这一版本上规划修改并保留稳定标识。
3. 生成 UTF-8 JSON 文件，字段为 `schemaVersion`、`name`、`viewport`、`nodes`、`edges`，更新可附带数值整数 `expectedRevision`。文件只含创作输入，不包含运行状态、缓存结果、服务端路径或秘密。
4. 运行导入脚本，将 JSON 保存到本机后端；脚本输出工作流标识、名称、版本、节点/连线数量和页面地址。
5. 在工作台逐项确认画布及执行预览，再明确执行真实模型任务。

共享示例见 [examples/codex-node-workflow.json](examples/codex-node-workflow.json)。它直接由前端 `createExampleWorkflow` 模板生成，包含人物和场景参考图、两条五秒分镜/首帧/视频链及成片节点。

在项目根目录导入为新工作流，替换下面的项目标识：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\import-workflow.ps1 `
    -ProjectId 'PROJECT_ID' `
    -FilePath .\examples\codex-node-workflow.json
```

更新已有工作流时，将读取到的版本随规划结果一起传入：

```powershell
$projectId = 'PROJECT_ID'
$workflowId = 'WORKFLOW_ID'
$current = Invoke-RestMethod -Uri ('http://127.0.0.1:8080/api/workflows/' + $workflowId)
$expectedRevision = $current.revision
# 在读取的图和版本上规划修改，保存为本机 UTF-8 JSON。
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\import-workflow.ps1 `
    -ProjectId $projectId `
    -WorkflowId $workflowId `
    -ExpectedRevision $expectedRevision `
    -FilePath .\examples\codex-node-workflow.json
```

脚本参数及版本规则：

| 参数 | 含义 |
|---|---|
| `ProjectId` | 必填，已有项目的后端标识 |
| `WorkflowId` | 可选，指定时更新这一项目下的已有工作流 |
| `FilePath` | 必填，本机 UTF-8 JSON 文件，最多 5 MiB |
| `ApiBaseUrl` | 可选，默认 `http://127.0.0.1:8080` |
| `ExpectedRevision` | 可选，已有工作流的明确期望版本 |

新建时先创建名称，再使用创建接口返回的版本导入。更新时版本优先级为：命令行 `ExpectedRevision`、文件 `expectedRevision`、最近一次 GET 的版本。明确版本必须为精确的正整数；JSON 中不能使用字符串、小数或指数形式。即使随后 GET 读到更新版本，明确传入的版本也不会被替换。HTTP 409 返回中文错误及非零退出码，需重新读取并规划修改后再次导入。

`ApiBaseUrl` 仅允许 localhost、127 回环地址或 ::1 的 HTTP/HTTPS，不接受鉴权、查询或片段；请求禁用代理与重定向。脚本只执行读取、创建工作流及导入接口，将 JSON 作为 UTF-8 请求体发送。生成节点不会因导入而执行。

后端负责最终的完整图、节点配置和循环校验。新建与导入是两次请求，导入若被后端拒绝，可能留下已创建的空白工作流，可在工作台查看。摘要中的画布地址使用默认前端端口 `5173`，前端实际端口以 Vite 输出为准。

## 本地验证

修改 Java 后端后，在根目录使用指定环境运行：

```powershell
$env:JAVA_HOME = 'D:\SORT\JDK\OPENJDK21'
& 'D:\download\maven\apache-maven-3.9.4\bin\mvn.cmd' -o `
    '-Dmaven.repo.local=D:\download\maven\apache-maven-3.9.4\self_repo' test
npm.cmd --prefix frontend test
npm.cmd --prefix frontend run build
```

本地导入集成测试位于 `src/test/scripts/import-workflow.test.ps1`，使用已启动的独立 H2 模拟 API（默认 `8091`）：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\src\test\scripts\import-workflow.test.ps1 `
    -ApiBaseUrl http://127.0.0.1:8091
```

Java 测试、导入集成测试和浏览器验收使用 H2 及模拟模型客户端，验证队列、协议、版本冲突和界面流程。模拟生成通过不代表真实账户已生成图片或视频；真实模型由用户在工作台核对任务后使用。本轮依赖审计记录为 0 个已知 npm 漏洞，后续可通过 `npm.cmd audit` 复核。

本地方案、验证记录和测试分别保存在 `docs/`、`src/test/` 及前端根目录的测试文件中，由 Git 忽略规则保留本地。代码需经过编译、测试与审核，并等待用户确认后才提交或推送。

## 选用历史生成结果

在图片或视频节点属性中展开“历史结果”，预览不同模型的成果，点击“使用此结果”。也可以从执行历史打开原任务详情，再选用该成果。列表按真实生成任务显示模型与时间，同一文件的复用记录合并展示。

选用会保存当前产物，刷新页面后继续使用；生成配置、提示词与原任务历史保留，选用本身不再请求模型。图片切换会将相关视频等下游标为需要更新，视频切换会让成片需要重新合成。已经运行的旧任务完成后仍记入历史，不能覆盖手选版本。

这项更新包含后端接口，更新代码后需要重启后端，并刷新前端页面。只在当前节点选择本项目已有且可用的成功产物；失败、未完成或文件失效的成果不能采用。

## 自动声音与失败重试

先保存工作流，在“声音制作”面板核对角色声线、对白时间、引用、音效和配乐。选择镜头后保存并预览，明确确认后才创建声音生成批次。后台会生成声音、逐镜混音并合成带声成片，保留原视频。

批次支持“一键重试失败项（N）”，只将明确可重试失败项重新排队，保留成功结果和历史。默认声音全局并发为1；并发额度错误按30、60、120秒退避，最多自动延后3次。提交结果不明时必须先核对，不会自动重复提交。

可在本机配置中设置 `vedio.sound-tasks.max-concurrent`，应依据供应商账号额度调整；其他应用共享该账号时可能仍需等待全局冷却。声音批次完成后可直接播放或下载带声成片。
