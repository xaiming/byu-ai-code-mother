export interface NavigationItem {
  label: string
  path: string
}

// path 对应 router 中配置的路由地址。
export const navigationItems: NavigationItem[] = [{ label: '首页', path: '/' }]
