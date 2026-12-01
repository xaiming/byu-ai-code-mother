// 普通请求、SSE 使用后端地址，生成文件预览由 Nginx 单独提供。
// 本地页面与 API 使用相同主机，避免 localhost / 127.0.0.1 混用使会话 Cookie 无法发送。
const localApiHost = window.location.hostname === '127.0.0.1' ? '127.0.0.1' : 'localhost'
export const API_BASE_URL = (
  import.meta.env.VITE_API_BASE_URL || `http://${localApiHost}:8123/api`
).replace(/\/$/, '')

export const PREVIEW_BASE_URL = (
  import.meta.env.VITE_PREVIEW_BASE_URL || `http://${localApiHost}:8082`
).replace(/\/+$/, '')

export const FEATURED_PRIORITY = 99
export const USER_PAGE_SIZES = [6, 12, 20]
export const CODE_GEN_OPTIONS = [
  { label: 'Vue 工程', value: 'vue_project' },
  { label: '多文件网站', value: 'multi_file' },
  { label: '单文件 HTML', value: 'html' },
]

export function getCodeGenTypeLabel(value?: string) {
  return CODE_GEN_OPTIONS.find((option) => option.value === value)?.label ?? value
}

export function getPreviewUrl(app: API.AppVO) {
  if (!app.id || !app.codeGenType) return ''
  const baseUrl = `${PREVIEW_BASE_URL}/${encodeURIComponent(app.codeGenType)}_${encodeURIComponent(app.id)}/`
  return app.codeGenType === 'vue_project' ? `${baseUrl}dist/index.html` : baseUrl
}

export function httpUrl(value?: string) {
  if (!value) return ''
  try {
    const url = new URL(value, window.location.origin)
    return ['http:', 'https:'].includes(url.protocol) ? url.href : ''
  } catch {
    return ''
  }
}
