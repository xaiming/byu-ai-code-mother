import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import {
  userControllerGetLoginUser,
  userControllerLogout,
  userControllerUserLogin,
} from '@/api/userController'
import { errorMessage, unwrap } from '@/utils/error'
import { PermissionError } from '@/access/permissionError'
import checkAccess from '@/access/checkAccess'
import ACCESS_ENUM from '@/access/accessEnum'

export const useLoginUserStore = defineStore('loginUser', () => {
  const user = ref<API.LoginUserVO | null>(null)
  const initialized = ref(false)
  const isAdmin = computed(() => checkAccess(user.value, ACCESS_ENUM.ADMIN))
  const loading = ref(false)
  const loadError = ref('')
  let pending: Promise<boolean> | undefined
  let revision = 0

  async function fetchLoginUser() {
    if (pending) return pending
    const currentRevision = revision
    loading.value = true
    loadError.value = ''
    pending = (async () => {
      try {
        const { data } = await userControllerGetLoginUser({ timeout: 10000 })
        const latestUser = unwrap(data)
        if (currentRevision === revision) {
          user.value = latestUser
          initialized.value = true
        }
        return true
      } catch (error) {
        if (currentRevision !== revision) return true
        if (error instanceof PermissionError && error.kind === 'unauthenticated') {
          clearLoginUser()
          return true
        }
        // 网络故障或服务器异常时保留已有用户，不推断为未登录。
        loadError.value = errorMessage(error)
        return false
      } finally {
        loading.value = false
      }
    })()
    try {
      return await pending
    } finally {
      pending = undefined
    }
  }

  function clearLoginUser() {
    revision++
    user.value = null
    initialized.value = true
    loadError.value = ''
  }

  async function login(values: API.UserLoginRequest) {
    const { data } = await userControllerUserLogin(values)
    const loginUser = unwrap(data)
    revision++
    user.value = loginUser
    initialized.value = true
    loadError.value = ''
  }

  async function logout() {
    const { data } = await userControllerLogout()
    if (!unwrap(data)) throw new Error('退出失败，请重试')
    clearLoginUser()
  }

  return {
    user,
    initialized,
    isAdmin,
    loading,
    loadError,
    fetchLoginUser,
    clearLoginUser,
    login,
    logout,
  }
})
