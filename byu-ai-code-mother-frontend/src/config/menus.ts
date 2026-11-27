export interface NavigationItem {
  label: string
  path: string
}

// path 对应 router 中配置的路由地址。
export const navigationItems: NavigationItem[] = [
  { label: '首页', path: '/' },
  { label: '用户管理', path: '/admin/userManage' },
  { label: '应用管理', path: '/admin/appManage' },
  { label: '对话管理', path: '/admin/chatHistoryManage' },
]
