import { createRouter, createWebHistory } from 'vue-router'
import HomePage from '../pages/HomePage.vue'
import UserLoginPage from '@/pages/user/UserLoginPage.vue'
import UserRegisterPage from '@/pages/user/UserRegisterPage.vue'
import UserManagePage from '@/pages/admin/UserManagePage.vue'
import ACCESS_ENUM from '@/access/accessEnum'

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes: [
    {
      path: '/',
      name: '主页',
      component: HomePage,
    },
    {
      path: '/user/login',
      name: '用户登录',
      component: UserLoginPage,
    },
    {
      path: '/user/register',
      name: '用户注册',
      component: UserRegisterPage,
    },
    {
      path: '/user/profile',
      name: '个人资料',
      component: () => import('@/pages/user/UserProfilePage.vue'),
      meta: { access: ACCESS_ENUM.USER },
    },
    {
      path: '/admin/userManage',
      name: '用户管理',
      component: UserManagePage,
      meta: { access: ACCESS_ENUM.ADMIN },
    },
    {
      path: '/app/chat/:id',
      name: '应用生成',
      component: () => import('@/pages/app/AppChatPage.vue'),
      meta: { access: ACCESS_ENUM.USER, workspace: true },
    },
    {
      path: '/app/edit/:id',
      name: '应用信息修改',
      component: () => import('@/pages/app/AppEditPage.vue'),
      meta: { access: ACCESS_ENUM.USER },
    },
    {
      path: '/admin/appManage',
      name: '应用管理',
      component: () => import('@/pages/admin/AppManagePage.vue'),
      meta: { access: ACCESS_ENUM.ADMIN },
    },
    {
      path: '/admin/chatHistoryManage',
      name: '对话管理',
      component: () => import('@/pages/admin/ChatHistoryManagePage.vue'),
      meta: { access: ACCESS_ENUM.ADMIN },
    },
    { path: '/403', component: () => import('@/pages/ForbiddenPage.vue') },
    { path: '/access-error', component: () => import('@/pages/AccessErrorPage.vue') },
  ],
})

export default router
