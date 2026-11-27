import { API_BASE_URL } from '@/config/app'
import request, { handlePermission } from '@/request'
import { unwrap } from '@/utils/error'
import { consumeSse } from '@/utils/sse'

export class GenerationStoppedError extends Error {}

/** 生成接口不能使用普通 Axios JSON 请求，否则无法逐片显示 AI 回复。 */
export async function generateApp(
  appId: string,
  message: string | undefined,
  signal: AbortSignal,
  onChunk: (text: string) => void,
  onStarted: (generationId: string) => void,
) {
  const params = new URLSearchParams({ appId })
  // 省略初始消息，由服务端检查历史并使用应用保存的初始提示词。
  if (message !== undefined) params.set('message', message)
  return readGeneration('/app/chat/gen/code', params, signal, onChunk, onStarted)
}

export function watchAppGeneration(
  appId: string,
  signal: AbortSignal,
  onChunk: (text: string) => void,
  onStarted: (generationId: string) => void,
) {
  return readGeneration(
    '/app/chat/gen/stream',
    new URLSearchParams({ appId }),
    signal,
    onChunk,
    onStarted,
  )
}

export async function stopAppGeneration(appId: string, generationId: string) {
  const { data } = await request<{ code: number; data?: boolean; message?: string }>(
    '/app/chat/gen/stop',
    { method: 'POST', params: { appId, generationId } },
  )
  return unwrap(data)
}

async function readGeneration(
  path: string,
  params: URLSearchParams,
  signal: AbortSignal,
  onChunk: (text: string) => void,
  onStarted: (generationId: string) => void,
) {
  const response = await fetch(`${API_BASE_URL}${path}?${params}`, {
    credentials: 'include',
    headers: { Accept: 'text/event-stream' },
    signal,
  })
  if (!response.ok || !response.headers.get('content-type')?.includes('text/event-stream')) {
    const body = await response.json().catch(() => undefined)
    handlePermission(response.status, body, path)
    throw new Error(body?.message || `无法开始生成（HTTP ${response.status}）`)
  }
  if (!response.body) throw new Error('浏览器无法读取流式响应，请更新浏览器后重试')
  let outcome: 'done' | 'chat' | 'idle' | undefined
  await consumeSse(response.body, ({ event, data }) => {
    let payload: {
      d?: string
      code?: number
      message?: string
      generationId?: string
      replyType?: string
    }
    try {
      payload = JSON.parse(data)
    } catch {
      throw new Error('生成服务返回了无效的消息，请重试')
    }
    if (event === 'error' || (payload.code !== undefined && payload.code !== 0)) {
      handlePermission(undefined, payload, path)
      if (payload.code === 50002) throw new GenerationStoppedError(payload.message || '生成已中断')
      throw new Error(payload.message || '应用生成失败，请稍后重试')
    }
    if (event === 'done' || event === 'idle') {
      outcome = event === 'done' && payload.replyType === 'chat' ? 'chat' : event
      return false
    }
    if (event === 'started' && payload.generationId) onStarted(payload.generationId)
    if (typeof payload.d === 'string') onChunk(payload.d)
  })
  if (signal.aborted) throw new DOMException('已停止生成', 'AbortError')
  if (!outcome) throw new Error('生成连接意外中断，请重新打开对话查看生成结果')
  return outcome
}
