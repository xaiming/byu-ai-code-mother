type CodePart = {
  type: 'code'
  content: string
  language: string
  closed: boolean
  fileName?: string
}

export type MessagePart = { type: 'text'; content: string } | CodePart

const sourcePath =
  /^(?:[\p{L}\p{N}_.@ -]+[\\/])*(?:[\p{L}\p{N}_.@ -]*\.[\w-]+|Dockerfile|Makefile|README)$/u

function readFileName(text: string) {
  const name = text.trim().replace(/^[`"']|[`"']$/g, '')
  return sourcePath.test(name) ? name.replace(/\\/g, '/') : undefined
}

function readFenceInfo(info: string) {
  const [, token = '', extra = ''] = /^(\S*)(?:\s+(.+))?$/.exec(info.trim()) || []
  const tokenFile = readFileName(token)
  const fileName = tokenFile ?? readFileName(extra.replace(/^filename=/i, ''))
  const extension = tokenFile?.match(/\.([^./]+)$/)?.[1]
  const language = tokenFile ? (extension ?? '') : token
  return fileName ? { language, fileName } : { language }
}

/** 仅解析围栏代码块，正文继续按文本显示，保留代码中的缩进与换行。 */
export function parseMessageContent(content: string): MessagePart[] {
  const parts: MessagePart[] = []
  const lines = content.match(/[^\r\n]*(?:\r\n|\r|\n|$)/g) || []
  let text = ''
  let block: (Omit<CodePart, 'type' | 'closed'> & { fence: string }) | undefined

  function appendBlock(closed: boolean) {
    if (block) {
      const { content, language, fileName } = block
      parts.push({ type: 'code', content, language, closed, ...(fileName && { fileName }) })
    }
  }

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
        appendBlock(true)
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
    block = { fence: opening[1]!, ...readFenceInfo(opening[2]!), content: '' }
  }
  // SSE 尚未返回闭合围栏时，已有内容同样按代码显示。
  appendBlock(false)
  if (text) parts.push({ type: 'text', content: text })
  return parts
}

const rawHtmlStart = /^\s*(?:<!doctype\s+html\b|<!--|<[a-z][a-z0-9:_-]*(?=[\s/>]))/i
const toolActions = {
  读取目录: null,
  读取文件: null,
  退出工具调用: null,
  写入文件: 'write',
  修改文件: 'modify',
  删除文件: 'delete',
} as const
const toolLine = new RegExp(
  `^\\[(选择工具|工具调用)\\]\\s+(${Object.keys(toolActions).join('|')})(?:\\s+(.+))?$`,
)
type ToolName = keyof typeof toolActions
type FileAction = 'code' | 'write' | 'modify' | 'delete'
type CodeSection = { code: CodePart; label?: string }

export type ReplyFile = {
  id: string
  name: string
  action: FileAction
  sections: CodeSection[]
}

type ToolCall = {
  name: ToolName
  path: string
  sections: CodeSection[]
  label?: string
  failure?: string
}

function nativeFileName(language: string, codeGenType?: string) {
  const normalized = language.toLowerCase().replace(/^language-/, '')
  if (normalized === 'html' && (codeGenType === 'html' || codeGenType === 'multi_file')) {
    return 'index.html'
  }
  if (codeGenType === 'multi_file') {
    if (normalized === 'css') return 'style.css'
    if (normalized === 'js' || normalized === 'javascript') return 'script.js'
  }
}

function headingFileName(line: string) {
  return readFileName(
    line
      .trim()
      .replace(/^(?:#{1,6}\s+|[-*]\s+|\d+\.\s+)/, '')
      .replace(/^(?:文件名?|File)\s*[:：]\s*/i, '')
      .replace(/[:：]$/, '')
      .replace(/^\*\*|\*\*$/g, ''),
  )
}

/** 把历史和流式回复中的工具事件及代码归到对应文件，保留普通回复文字。 */
export function summarizeMessageContent(content: string, codeGenType?: string, streaming = false) {
  const parts = parseMessageContent(content)
  if (codeGenType === 'html' && parts.length === 1 && rawHtmlStart.test(content)) {
    parts[0] = { type: 'code', content, language: 'html', closed: !streaming }
  }

  const tools = new Set<ToolName>()
  const files = new Map<string, ReplyFile>()
  const prose: string[] = []
  const failures: string[] = []
  let pendingTool: ToolName | undefined
  let call: ToolCall | undefined
  let hintedFile: string | undefined

  function addFile(name: string | undefined, action: FileAction, sections: CodeSection[]) {
    const id = name ? `file:${name}` : `snippet:${files.size}`
    const earlier = files.get(id)
    files.set(id, {
      id,
      name: name ?? '代码片段',
      action,
      sections: action === 'modify' ? [...(earlier?.sections ?? []), ...sections] : sections,
    })
  }

  function finishCall() {
    if (!call) return
    const action = toolActions[call.name]
    if (call.failure) {
      failures.push(`${call.name}${call.path ? ` ${call.path}` : ''} · ${call.failure}`)
    } else if (action && call.path) {
      addFile(call.path, action, call.sections)
    }
    call = undefined
  }

  for (const [index, part] of parts.entries()) {
    if (part.type === 'code') {
      if (call && ((call.name === '写入文件' && call.sections.length === 0) || call.label)) {
        call.sections.push({ code: part, label: call.label })
        call.label = undefined
      } else {
        finishCall()
        addFile(nativeFileName(part.language, codeGenType) ?? part.fileName ?? hintedFile, 'code', [
          { code: part },
        ])
      }
      hintedFile = undefined
      continue
    }

    const lines = part.content.split(/(?<=\n)|(?<=\r)(?!\n)/)
    let lastTextLine = lines.length - 1
    while (lastTextLine >= 0 && !lines[lastTextLine]?.trim()) lastTextLine--
    for (const [lineIndex, line] of lines.entries()) {
      const value = line.trim()
      const tool = toolLine.exec(value)
      if (tool) {
        finishCall()
        const name = tool[2] as ToolName
        tools.add(name)
        pendingTool = tool[1] === '选择工具' ? name : undefined
        if (tool[1] === '工具调用') {
          call = { name, path: tool[3]?.replace(/\\/g, '/') || '', sections: [] }
        }
      } else if (call && /^工具执行失败[：:]/.test(value)) {
        call.failure = value
      } else if (call?.name === '修改文件' && /^(替换前|替换后|修改前|修改后)[：:]?$/.test(value)) {
        call.label = value.replace(/[：:]$/, '')
      } else {
        if (value) {
          finishCall()
          if (lineIndex === lastTextLine && parts[index + 1]?.type === 'code') {
            hintedFile = headingFileName(value)
            if (hintedFile) continue
          }
        }
        prose.push(line)
      }
    }
  }
  finishCall()
  return {
    text: prose
      .join('')
      .replace(/(?:\r?\n[ \t]*){3,}/g, '\n\n')
      .trim(),
    tools: [...tools],
    pendingTool: streaming ? pendingTool : undefined,
    failures,
    files: [...files.values()],
  }
}
