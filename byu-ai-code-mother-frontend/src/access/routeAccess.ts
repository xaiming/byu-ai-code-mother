import type { RouteLocationNormalized, RouteLocationResolved } from 'vue-router'
import checkAccess from './checkAccess'
import ACCESS_ENUM from './accessEnum'

type Route = Pick<RouteLocationNormalized | RouteLocationResolved, 'matched'>
type LoginUser = Parameters<typeof checkAccess>[0]

// 逐层检查，子路由不能覆盖父级路由的权限限制。
export function canAccessRoute(user: LoginUser, route: Route): boolean {
  return route.matched.every((record) => checkAccess(user, record.meta.access))
}

export function requiresLogin(route: Route): boolean {
  return route.matched.some(
    (record) => record.meta.access && record.meta.access !== ACCESS_ENUM.NOT_LOGIN,
  )
}
