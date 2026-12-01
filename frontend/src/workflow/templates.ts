import { createEdge, createNode, normalizeGraph } from './graph'
import type { NodeType, TargetPort, WorkflowGraph, WorkflowNode } from './types'

interface ExampleNodeDetails {
  title: string
  content: string
  x: number
  y: number
  config?: Record<string, unknown>
}

function exampleNode(id: string, type: NodeType, details: ExampleNodeDetails): WorkflowNode {
  const node = createNode(type, { x: details.x, y: details.y }, [])
  return {
    ...node,
    id,
    title: details.title,
    content: details.content,
    config: { ...node.config, ...details.config },
    status: 'READY',
  }
}

/** 原创两镜漫剧草稿，仅提供可审查的节点和连线，不自动创建生成任务。 */
export function createExampleWorkflow(): WorkflowGraph {
  const nodes: WorkflowNode[] = [
    exampleNode('brief', 'BRIEF', {
      title: '需求：雨后送信',
      content: '制作一段十秒原创漫剧，由两个五秒镜头组成。青年邮差林岚在雨后的山城替邻居送信，'
        + '故事温暖克制，画面从湿润石阶转到桥边灯笼。保持同一角色、服装、时间和水彩美术连续，'
        + '横屏 16:9，无字幕、无品牌标志。执行前逐项审查分镜、参考图和费用预览。',
      x: 0,
      y: 240,
    }),
    exampleNode('character', 'CHARACTER', {
      title: '人物：原创邮差林岚',
      content: '林岚，二十二岁，黑色短发、棕色眼睛，左眉有一道浅疤。穿靛蓝短斗篷、米白衬衫、'
        + '深灰长裤和棕色短靴，斜挎旧皮邮包，胸前只有一枚铜色圆扣。两镜中发型、服装和邮包保持一致，'
        + '神情安静坚定。人物为原创设计。',
      x: 320,
      y: 0,
    }),
    exampleNode('story', 'STORY', {
      title: '剧情：把一封信送到桥边',
      content: '雨停后，林岚沿石阶缓步上行，轻按邮包确认信件。随后来到桥边，将未封口的信轻轻放入'
        + '邻居的铜色信箱，暖灯照亮她的侧脸。两镜均不说话，以脚步、滴水和纸张轻响表现情绪。',
      x: 320,
      y: 240,
    }),
    exampleNode('background', 'BACKGROUND', {
      title: '背景：雨后的青石山城',
      content: '同一场雨后的傍晚，山城青石阶与拱桥相邻。青蓝湿石、木质屋檐、暖金灯笼和远处雾气'
        + '构成空间。道路无车辆、无路人，信箱为桥边的铜色旧信箱；两镜保持光照与天气一致。',
      x: 320,
      y: 480,
    }),
    exampleNode('art_style', 'ART_STYLE', {
      title: '美术：温暖水彩漫剧',
      content: '清晰二维水彩漫剧，细线稿与轻微纸张纹理，低饱和青蓝背景配暖金灯光。人物比例自然，'
        + '面部与手部结构稳定；光线柔和，镜头运动缓慢。避免写实摄影、三维塑料质感和夸张表情。',
      x: 320,
      y: 720,
    }),
    exampleNode('character_reference', 'IMAGE', {
      title: '人物参考图：林岚三分之四侧面',
      content: '原创林岚的全身三分之四侧面参考图：黑短发、左眉浅疤、靛蓝短斗篷、米白衬衫、'
        + '灰裤棕靴、旧皮邮包和一枚铜色圆扣。温暖水彩、细线稿，纯净青蓝背景，神情安静坚定。',
      x: 660,
      y: 0,
    }),
    exampleNode('scene_reference', 'IMAGE', {
      title: '场景参考图：石阶与桥边灯笼',
      content: '雨后傍晚山城的连续场景参考图：青石阶通向拱桥，木屋檐滴水，桥边暖金灯笼与铜色旧信箱，'
        + '远处青蓝薄雾。温暖二维水彩、细线稿、纸张纹理，画面无人物、无文字。',
      x: 660,
      y: 480,
    }),
    exampleNode('shot_1', 'SHOT', {
      title: '分镜一：林岚踏上湿石阶',
      content: '五秒中景，林岚沿石阶缓步上行，靛蓝斗篷与邮包保持人物设定。画面维持青蓝湿石与暖金灯光，'
        + '温暖水彩、细线稿。动作从扶住邮包开始，到抬头望向桥边结束。',
      x: 1000,
      y: 120,
      config: {
        shotNumber: 1,
        durationSeconds: 5,
        visualDescription: '林岚在雨后青石阶上，黑短发、靛蓝斗篷、旧邮包，木屋檐与暖灯在后景。',
        videoPrompt: '五秒中景缓慢跟随林岚上行两步，手轻按邮包后抬头，斗篷轻动。保持脸部和服装稳定，'
          + '青蓝水彩背景与暖灯连续，只有轻脚步和滴水声，无对白、无字幕。',
      },
    }),
    exampleNode('shot_2', 'SHOT', {
      title: '分镜二：林岚将信放入旧信箱',
      content: '五秒中近景，林岚在同一傍晚来到桥边，靛蓝斗篷、铜扣和旧邮包与前镜一致。暖灯映亮侧脸，'
        + '她将信轻放进铜色旧信箱，温暖水彩与青蓝背景连续。',
      x: 1000,
      y: 520,
      config: {
        shotNumber: 2,
        durationSeconds: 5,
        visualDescription: '同一林岚站在拱桥灯笼旁，靛蓝斗篷、旧邮包，手持素色信封靠近铜色旧信箱。',
        videoPrompt: '五秒中近景从侧面缓慢推近，林岚将素色信封轻放入铜色旧信箱，手收回后轻呼一口气。'
          + '脸部、靛蓝斗篷与邮包稳定，雨后青蓝与暖金水彩色调连续，只有纸响和微风，无对白、无字幕。',
      },
    }),
    exampleNode('first_frame_1', 'IMAGE', {
      title: '首帧一：石阶上的林岚',
      content: '林岚站在湿润青石阶下段，黑短发、左眉浅疤、靛蓝斗篷、米白衬衫、灰裤棕靴、旧邮包和铜扣。'
        + '右手扶邮包，身体朝桥边，温暖二维水彩、细线稿，青蓝石阶与暖金屋灯，16:9 中景。'
        + '严格参照人物和场景参考图维持造型与光线。',
      x: 1320,
      y: 120,
    }),
    exampleNode('first_frame_2', 'IMAGE', {
      title: '首帧二：桥边信箱旁的林岚',
      content: '同一林岚来到拱桥边铜色旧信箱旁，黑短发、左眉浅疤、靛蓝斗篷、旧邮包和铜扣完全一致。'
        + '右手拿着素色信封，温暖二维水彩、细线稿，暖金灯笼映亮侧脸，青蓝湿石和远雾，16:9 中近景。'
        + '严格参照人物和场景参考图保持两镜连续。',
      x: 1320,
      y: 520,
    }),
    exampleNode('video_1', 'VIDEO', {
      title: '视频一：石阶缓步五秒',
      content: '使用首帧一与分镜一的动作。林岚扶邮包、上行两步、抬头望桥，保持靛蓝斗篷与水彩美术连续。',
      x: 1640,
      y: 120,
      config: { durationSeconds: 5 },
    }),
    exampleNode('video_2', 'VIDEO', {
      title: '视频二：放信入箱五秒',
      content: '使用首帧二与分镜二的动作。林岚将信轻放入信箱，手收回后轻呼气，保持靛蓝斗篷与水彩美术连续。',
      x: 1640,
      y: 520,
      config: { durationSeconds: 5 },
    }),
    exampleNode('render', 'RENDER', {
      title: '成片：雨后送信',
      content: '按分镜一、分镜二的顺序合成十秒成片，保留生成音频。先审查两段视频的一致性，再明确执行合成。',
      x: 1960,
      y: 320,
    }),
  ]
  const graph: WorkflowGraph = {
    schemaVersion: 1,
    id: '',
    projectId: '',
    name: '原创示例：雨后送信',
    revision: 1,
    updatedAt: null,
    viewport: { x: 0, y: 0, zoom: 0.65 },
    nodes,
    edges: [],
  }
  const connections: [string, string, TargetPort][] = [
    ['brief', 'character', 'context'],
    ['brief', 'story', 'context'],
    ['brief', 'background', 'context'],
    ['brief', 'art_style', 'context'],
    ['character', 'character_reference', 'context'],
    ['art_style', 'character_reference', 'context'],
    ['background', 'scene_reference', 'context'],
    ['art_style', 'scene_reference', 'context'],
    ['story', 'shot_1', 'context'],
    ['character', 'shot_1', 'context'],
    ['background', 'shot_1', 'context'],
    ['art_style', 'shot_1', 'context'],
    ['story', 'shot_2', 'context'],
    ['character', 'shot_2', 'context'],
    ['background', 'shot_2', 'context'],
    ['art_style', 'shot_2', 'context'],
    ['shot_1', 'first_frame_1', 'context'],
    ['shot_2', 'first_frame_2', 'context'],
    ['character_reference', 'first_frame_1', 'referenceImage'],
    ['scene_reference', 'first_frame_1', 'referenceImage'],
    ['character_reference', 'first_frame_2', 'referenceImage'],
    ['scene_reference', 'first_frame_2', 'referenceImage'],
    ['shot_1', 'video_1', 'context'],
    ['shot_2', 'video_2', 'context'],
    ['first_frame_1', 'video_1', 'firstFrame'],
    ['first_frame_2', 'video_2', 'firstFrame'],
    ['video_1', 'render', 'video'],
    ['video_2', 'render', 'video'],
  ]
  for (const [index, [source, target, targetHandle]] of connections.entries()) {
    graph.edges.push({
      ...createEdge(graph, { source, target, targetHandle }),
      id: `example_edge_${index + 1}`,
    })
  }
  return normalizeGraph(graph)
}
