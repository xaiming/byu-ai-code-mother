import axios from 'axios'
import { message } from 'ant-design-vue'
import { PermissionError } from '@/access/permissionError'

export function showError(error: unknown) {
  if (error instanceof PermissionError && error.handled) return
  message.error(errorMessage(error))
}

export function errorMessage(error: unknown): string {
  if (axios.isAxiosError(error)) return error.response?.data?.message || '网络请求失败，请稍后重试'
  return error instanceof Error ? error.message : '操作失败，请稍后重试'
}

export function unwrap<T>(result: { code?: number; data?: T; message?: string }): T {
  if (result.code !== 0 || result.data === undefined || result.data === null) {
    throw new Error(result.message || '操作失败，请稍后重试')
  }
  return result.data
}
