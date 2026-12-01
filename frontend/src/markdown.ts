import type { ShotInput } from './api'

export function parseScriptMarkdown(fileName: string, source: string) {
  const content = source.replace(/^\uFEFF/, '')
  if (!content.trim()) throw new Error('剧本文件为空')
  const heading = content.match(/^#\s+(.+)$/m)
  const title = heading?.[1].trim() || fileName.replace(/\.md$/i, '').trim()
  if (!title) throw new Error('剧本标题为空')
  return { title, content }
}

export function parseShotsMarkdown(source: string): ShotInput[] {
  const normalized = source.replace(/^\uFEFF/, '').replace(/\r\n/g, '\n')
  const sections = normalized
    .split(/(?=^##\s*镜头\s*\d+\s*$)/m)
    .filter((part) => /^##\s*镜头\s*\d+\s*$/.test(part.split('\n')[0]))
  if (!sections.length) throw new Error('未找到“## 镜头 1”格式的分镜')
  const numbers = new Set<number>()
  return sections.map((section) => {
    const lines = section.trim().split('\n')
    const shotNumber = Number(lines.shift()!.match(/\d+/)![0])
    if (numbers.has(shotNumber)) throw new Error(`镜头 ${shotNumber} 编号重复`)
    numbers.add(shotNumber)
    const fields: Record<string, string[]> = {}
    let currentField = ''
    for (const line of lines) {
      const field = line.match(/^(画面描述|视频提示词|时长)\s*[：:]\s*(.*)$/)
      if (field) {
        currentField = field[1]
        fields[currentField] = [field[2]]
      } else if (currentField && line.trim()) {
        fields[currentField].push(line.trim())
      }
    }
    const visualDescription = fields['画面描述']?.join('\n').trim()
    const videoPrompt = fields['视频提示词']?.join('\n').trim()
    const durationText = fields['时长']?.join('').trim()
    const duration = durationText?.match(/^(\d+)\s*(?:秒|s)?$/i)
    if (!visualDescription || !videoPrompt || !duration || shotNumber < 1
      || Number(duration?.[1]) < 1 || Number(duration?.[1]) > 60) {
      throw new Error(`镜头 ${shotNumber} 缺少画面描述、视频提示词或有效时长`)
    }
    return { shotNumber, visualDescription, videoPrompt, durationSeconds: Number(duration[1]) }
  })
}
