import ACCESS_ENUM, { type Access } from './accessEnum'

type LoginUser = Pick<API.LoginUserVO, 'id' | 'userRole'> | null | undefined

// 公开页面无需登录；USER 表示已登录；ADMIN 仅允许管理员。
export default function checkAccess(
  user: LoginUser,
  access: Access = ACCESS_ENUM.NOT_LOGIN,
): boolean {
  if (access === ACCESS_ENUM.NOT_LOGIN) return true
  if (user?.id == null) return false
  if (access === ACCESS_ENUM.USER) return true
  if (access === ACCESS_ENUM.ADMIN) return user.userRole === ACCESS_ENUM.ADMIN
  return false
}
