import type { Pinia } from 'pinia'
import type { Router } from 'vue-router'
import { useLoginUserStore } from '@/stores/loginUser'
import { canAccessRoute, requiresLogin } from './routeAccess'
import { setPermissionErrorHandler } from '@/request'
import { message } from 'ant-design-vue'

export function setupAccessGuard(router: Router, pinia: Pinia) {
  let redirecting = false
  setPermissionErrorHandler((error) => {
    const store = useLoginUserStore(pinia)
    error.handled = true
    if (error.kind === 'unauthenticated') store.clearLoginUser()
    const current = router.currentRoute.value
    const target = error.kind === 'unauthenticated' ? '/user/login' : '/403'
    if (current.path === target || redirecting) return
    redirecting = true
    message.warning(error.message)
    const location =
      target === '/user/login'
        ? { path: target, query: { redirect: current.fullPath } }
        : { path: target }
    void router
      .replace(location)
      .catch(() => {
        message.error('页面跳转失败，请刷新后重试')
      })
      .finally(() => {
        redirecting = false
      })
  })

  router.beforeEach(async (to) => {
    if (!requiresLogin(to)) return
    const store = useLoginUserStore(pinia)
    if (!store.initialized || store.loadError) {
      const confirmed = await store.fetchLoginUser()
      if (!confirmed)
        return { path: '/access-error', query: { redirect: to.fullPath }, replace: true }
    }
    if (canAccessRoute(store.user, to)) return
    if (store.user?.id == null) {
      return { path: '/user/login', query: { redirect: to.fullPath }, replace: true }
    }
    return { path: '/403', replace: true }
  })
}
