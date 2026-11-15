# 全局权限管理

在路由 `meta.access` 中配置权限，未配置时为公开页面：

```ts
import ACCESS_ENUM from '@/access/accessEnum'

meta: {
  access: ACCESS_ENUM.NOT_LOGIN
} // 无需登录
meta: {
  access: ACCESS_ENUM.USER
} // 任意已登录用户
meta: {
  access: ACCESS_ENUM.ADMIN
} // 仅管理员
```

`main.ts` 注册全局守卫：未登录访问受限页面时跳转登录并保存原地址，已登录但权限不足跳转 `/403`。嵌套路由逐层校验权限。

导航菜单从对应路由读取权限，无需重复配置角色条件。按钮等局部操作可调用 `checkAccess(store.user, ACCESS_ENUM.ADMIN)`。

登录状态由 Pinia 的 `loginUser` Store 维护，并从后端 Session 获取。前端权限控制用于界面展示，接口权限由后端继续校验。

登录状态请求遇到网络或服务器故障时保留已有用户，受限页面展示可重试的错误页；只有明确的未登录响应才清除身份。公开页面通过导航栏提示重试。

请求层统一识别 HTTP 401/403 与业务码 40100/40101/40300。全局处理负责清除过期身份、去重提示和路由跳转，页面捕获错误时使用 `showError(error)`，避免重复提示。登录、注册及登录状态探测接口由各自流程处理错误。

`openapi2ts.config.ts` 将 OpenAPI 的 `int64` 生成为 `string`，与后端 Long 序列化配置一致。用户 ID 不转成数字；分页计数只在展示时显式转换。
