import axios from 'axios'
import { message } from 'ant-design-vue'

const myAxios = axios.create({
  baseURL: 'http://localhost:8123/api',
  timeout: 60000,
  withCredentials: true,
})

myAxios.interceptors.request.use(
  (config) => config,
  (error) => Promise.reject(error),
)

myAxios.interceptors.response.use(
  (response) => {
    const isLoginUserRequest = response.config.url?.includes('user/get/login')
    const isLoginPage = window.location.pathname === '/user/login'

    if (response.data?.code === 40100 && !isLoginUserRequest && !isLoginPage) {
      message.warning('请先登录')
      window.location.href = `/user/login?redirect=${encodeURIComponent(window.location.href)}`
    }

    return response
  },
  (error) => Promise.reject(error),
)

export default myAxios
