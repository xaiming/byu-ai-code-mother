export interface SseEvent {
  event: string
  data: string
}

/** 按 SSE 行协议解析，支持跨网络分片的 UTF-8、CRLF、多行 data 和注释心跳。 */
export async function consumeSse(
  stream: ReadableStream<Uint8Array>,
  onEvent: (event: SseEvent) => boolean | void,
) {
  const reader = stream.getReader()
  const decoder = new TextDecoder()
  let buffer = ''
  let event = ''
  let data: string[] = []
  let stopped = false

  function line(value: string) {
    if (!value) {
      if (data.length)
        stopped = onEvent({ event: event || 'message', data: data.join('\n') }) === false
      event = ''
      data = []
      return
    }
    if (value.startsWith(':')) return
    const colon = value.indexOf(':')
    const field = colon < 0 ? value : value.slice(0, colon)
    let content = colon < 0 ? '' : value.slice(colon + 1)
    if (content.startsWith(' ')) content = content.slice(1)
    if (field === 'event') event = content
    if (field === 'data') data.push(content)
  }

  function drain(final = false) {
    while (!stopped) {
      const match = /[\r\n]/.exec(buffer)
      if (!match) break
      const index = match.index
      if (buffer[index] === '\r' && index === buffer.length - 1 && !final) break
      const length = buffer[index] === '\r' && buffer[index + 1] === '\n' ? 2 : 1
      const value = buffer.slice(0, index)
      buffer = buffer.slice(index + length)
      line(value)
    }
  }

  try {
    while (!stopped) {
      const chunk = await reader.read()
      if (chunk.done) {
        buffer += decoder.decode()
        drain(true)
        // 未以空行结束的事件不完整，不视为成功。
        break
      }
      buffer += decoder.decode(chunk.value, { stream: true })
      drain()
    }
  } finally {
    await reader.cancel().catch(() => undefined)
    reader.releaseLock()
  }
}
