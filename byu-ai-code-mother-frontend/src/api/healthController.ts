// @ts-ignore
/* eslint-disable */
import request from '@/request'

/** 健康检查 GET /health/ */
export async function healthControllerHealth(options?: { [key: string]: any }) {
  return request<string>('/health/', { method: 'GET', ...(options || {}) })
}
