import axios from 'axios'
import { PermissionError, permissionKind } from '@/access/permissionError'
import { API_BASE_URL } from '@/config/app'

let permissionHandler: ((error: PermissionError) => void) | undefined

export function setPermissionErrorHandler(handler: (error: PermissionError) => void) {
  permissionHandler = handler
}

export function handlePermission(status: number | undefined, data: unknown, url?: string) {
  const body =
    data && typeof data === 'object' ? (data as { code?: number; message?: string }) : undefined
  const kind = permissionKind(status, body?.code)
  if (!kind) return
  const error = new PermissionError(
    kind,
    body?.message || (kind === 'unauthenticated' ? '登录已失效，请重新登录' : '没有权限执行此操作'),
  )
  // 登录状态探测和认证表单自行处理失败，不触发全局跳转。
  const path = url?.split('?')[0]?.replace(/\/$/, '')
  if (
    !['/user/get/login', '/user/login', '/user/register'].some((endpoint) =>
      path?.endsWith(endpoint),
    )
  ) {
    permissionHandler?.(error)
  }
  throw error
}

const myAxios = axios.create({
  baseURL: API_BASE_URL,
  timeout: 60000,
  withCredentials: true,
})

myAxios.interceptors.request.use(
  (config) => config,
  (error) => Promise.reject(error),
)

myAxios.interceptors.response.use(
  (response) => {
    handlePermission(response.status, response.data, response.config.url)
    return response
  },
  (error: unknown) => {
    if (axios.isAxiosError(error))
      handlePermission(error.response?.status, error.response?.data, error.config?.url)
    return Promise.reject(error)
  },
)

export default myAxios
