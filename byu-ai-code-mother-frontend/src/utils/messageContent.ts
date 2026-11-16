export type MessagePart =
  | { type: 'text'; content: string }
  | { type: 'code'; content: string; language: string; closed: boolean }

/** 仅解析围栏代码块，正文继续按文本显示，保留代码中的缩进与换行。 */
export function parseMessageContent(content: string): MessagePart[] {
  const parts: MessagePart[] = []
  const lines = content.match(/[^\r\n]*(?:\r\n|\r|\n|$)/g) || []
  let text = ''
  let block: { fence: string; language: string; content: string } | undefined

  for (const line of lines) {
    if (!line) continue
    const value = line.replace(/(?:\r\n|\r|\n)$/, '')
    if (block) {
      const closing = /^ {0,3}(`{3,}|~{3,})[ \t]*$/.exec(value)
      if (
        closing &&
        closing[1]![0] === block.fence[0] &&
        closing[1]!.length >= block.fence.length
      ) {
        parts.push({ type: 'code', content: block.content, language: block.language, closed: true })
        block = undefined
      } else {
        block.content += line
      }
      continue
    }
    const opening = /^ {0,3}(`{3,}|~{3,})([^`\r\n]*)$/.exec(value)
    if (!opening) {
      text += line
      continue
    }
    if (text) parts.push({ type: 'text', content: text })
    text = ''
    block = { fence: opening[1]!, language: opening[2]!.trim().split(/\s+/)[0] || '', content: '' }
  }
  // SSE 尚未返回闭合围栏时，已有内容同样按代码显示。
  if (block)
    parts.push({ type: 'code', content: block.content, language: block.language, closed: false })
  if (text) parts.push({ type: 'text', content: text })
  return parts
}
