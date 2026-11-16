import { API_BASE_URL } from '@/config/app'
import { handlePermission } from '@/request'
import { consumeSse } from '@/utils/sse'

/** 生成接口不能使用普通 Axios JSON 请求，否则无法逐片显示 AI 回复。 */
export async function generateApp(
  appId: string,
  message: string,
  signal: AbortSignal,
  onChunk: (text: string) => void,
) {
  const params = new URLSearchParams({ appId, message })
  const response = await fetch(`${API_BASE_URL}/app/chat/gen/code?${params}`, {
    credentials: 'include',
    headers: { Accept: 'text/event-stream' },
    signal,
  })
  if (!response.ok || !response.headers.get('content-type')?.includes('text/event-stream')) {
    const body = await response.json().catch(() => undefined)
    handlePermission(response.status, body, '/app/chat/gen/code')
    throw new Error(body?.message || `无法开始生成（HTTP ${response.status}）`)
  }
  if (!response.body) throw new Error('浏览器无法读取流式响应，请更新浏览器后重试')
  let completed = false
  await consumeSse(response.body, ({ event, data }) => {
    let payload: { d?: string; code?: number; message?: string }
    try {
      payload = JSON.parse(data)
    } catch {
      throw new Error('生成服务返回了无效的消息，请重试')
    }
    if (event === 'error' || (payload.code !== undefined && payload.code !== 0)) {
      handlePermission(undefined, payload, '/app/chat/gen/code')
      throw new Error(payload.message || '应用生成失败，请稍后重试')
    }
    if (event === 'done') {
      completed = true
      return false
    }
    if (typeof payload.d === 'string') onChunk(payload.d)
  })
  if (signal.aborted) throw new DOMException('已停止生成', 'AbortError')
  if (!completed) throw new Error('生成连接意外中断，文件可能尚未保存，请重试')
}
