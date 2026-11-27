# App 模块接口

管理接口沿用 User 模块的 POST 请求和 `BaseResponse` 返回格式，代码生成接口使用 GET 和 SSE。所有接口均需要登录，
管理员接口通过 `@AuthCheck(mustRole = UserConstant.ADMIN_ROLE)` 校验当前角色。
下表路径以 `/app` 为前缀；如果配置了服务端 context-path，还需加上该前缀。

| 权限 | 路径 | 参数 | 返回 data |
| --- | --- | --- | --- |
| 用户 | `/add` | JSON：`initPrompt` 必填 | 新应用 id |
| 用户 | `/deploy` | JSON：`appId` 必填 | AppDeployVO（含网站访问地址） |
| 用户 | `/update` | JSON：`id`、`appName` 必填 | boolean |
| 用户 | `/delete` | JSON：`id` 必填 | boolean |
| 用户 | `/get/vo?id=...` | 查询参数：`id` | AppVO（含创建者公开信息） |
| 用户 | `/my/list/page/vo` | JSON：分页、名称、排序 | Page&lt;AppVO&gt; |
| 用户 | `/good/list/page/vo` | JSON：分页、名称、排序 | Page&lt;AppVO&gt; |
| 管理员 | `/admin/delete` | JSON：`id` 必填 | boolean |
| 管理员 | `/admin/update` | JSON：`id` 及至少一个可修改字段 | boolean |
| 管理员 | `/admin/list/page` | JSON：AppQueryRequest | Page&lt;App&gt; |
| 管理员 | `/admin/get?id=...` | 查询参数：`id` | App |
| 用户 | GET `/chat/gen/code?appId=...&message=...` | 查询参数：`appId`，可选 `message` | SSE 事件流 |

用户只能修改、删除自己的应用；管理员通过管理员接口修改、删除任意应用。
登录用户可以查看其他应用的详情，以支持从精选列表进入详情页。

创建时应用名称取提示词前 12 个字符，代码生成类型默认为 `multi_file`，优先级为 `0`。
创建者以登录身份为准。用户修改仅接收名称；管理员可修改 `appName`、`cover`、`priority`，
未传入或为 null 的字段保留原值，空封面字符串可用于清除封面，优先级 `0` 可用于取消精选。
名称不能为空且最多 256 个字符；封面地址最多 512 个字符。

## 分页和筛选

```json
{
  "pageNum": 1,
  "pageSize": 10,
  "appName": "商城",
  "sortField": "createTime",
  "sortOrder": "descend"
}
```

`pageNum` 默认 1，`pageSize` 默认 10，均须大于 0。两个用户列表每页最多 20 条，
管理员列表不设置每页上限。名称支持模糊查询；默认按创建时间降序，并以 id 保证分页顺序稳定。
排序字段须为应用实体的字段名，排序方向为 `ascend` 或 `descend`。

用户列表仅采纳名称、分页、排序参数，服务端分别固定当前用户 id 或精选优先级，
客户端传入的其他筛选字段不会改变查询范围。

管理员支持所有非时间字段：`id`、`appName`、`cover`、`initPrompt`、`codeGenType`、
`deployKey`、`priority`、`userId`、`isDelete`。名称、封面和提示词支持模糊查询，其余字段精确匹配。
默认只返回未删除应用，显式传入 `isDelete: 1` 可查询已删除记录。

## 精选和删除

`AppConstant.GOOD_APP_PRIORITY` 定义精选优先级，当前为 `99`。管理员设置 `priority: 99`
后应用进入精选列表，设置为其他值后退出。删除使用 `isDelete` 逻辑删除，普通查询和详情不再返回该应用。

## 应用生成

1. 调用 `/add`，提交 `initPrompt` 并取得应用 id。
2. 对话页调用 `GET /api/app/chat/gen/code?appId=应用id`，省略 `message` 时自动使用数据库中的 `initPrompt`。
3. 后续修改仍调用该接口，通过 `message` 传入修改要求；后端读取该应用当前的代码作为上下文。

生成服务仅允许创建者调用，代码生成类型以数据库记录为准。
单文件输出到 `tmp/code_output/html_应用id/index.html`；多文件输出到
`tmp/code_output/multi_file_应用id/` 下的 `index.html`、`style.css` 和 `script.js`。
同一应用后续生成复用该目录，不同应用使用各自目录；目录命名与 `deployKey` 分离。
当前进程内同一应用同时只允许一条生成流，完成、失败或取消时释放占用。
多文件内容不完整时会尝试补生成缺失文件，完整校验通过后才写入。

响应为 UTF-8 编码的 `text/event-stream`：

```text
data:{"d":"代码片段，换行使用 JSON 转义\n"}

event:done
data:{}

```

普通消息的 `data` 是 JSON，取出 `d` 后按顺序拼接。`done` 表示生成结果已保存。
JSON 封装保留分片首尾空格、连续空格、制表符、换行和纯空白分片；前端直接拼接 `JSON.parse(event.data).d`，
不要对分片执行 `trim()`，也不要过滤纯空白分片。保存文件时，现有解析器会裁掉代码块整体首尾的空白，
代码内部的空格、缩进、换行及字符串中的空格保留。
登录、权限、参数、生成或保存失败时返回 `error` 事件，其 `data` 是包含 `code` 和 `message` 的 JSON，
失败流不会发送 `done`。生成接口的异步请求超时设置为 5 分钟。
前端收到 `done` 或 `error` 后应主动关闭连接，避免 EventSource 自动重连而重复生成。

```javascript
const params = new URLSearchParams({ appId })
// 后续修改时：params.set('message', '将背景改为蓝色')
const source = new EventSource(`/api/app/chat/gen/code?${params}`, {
  withCredentials: true,
})
source.onmessage = event => appendCode(JSON.parse(event.data).d)
source.addEventListener('done', () => source.close())
source.addEventListener('error', event => {
  source.close()
  if (event instanceof MessageEvent) {
    showError(JSON.parse(event.data).message)
  } else {
    showError('连接中断，请稍后重试')
  }
})
```

其中 `appendCode`、`showError` 由前端页面实现。浏览器传入的 `appId` 应保留为字符串，
避免雪花 id 在 JavaScript 数字中丢失精度。

## 生成网站预览

生成文件由 Nginx 直接服务，默认预览端口为 8082，不经过 Java Controller：

```text
http://127.0.0.1:8082/{codeGenType}_{appId}/           -> tmp/code_output/{codeGenType}_{appId}/index.html
http://127.0.0.1:8082/{codeGenType}_{appId}/style.css  -> 同目录 style.css
http://127.0.0.1:8082/{codeGenType}_{appId}/script.js  -> 同目录 script.js
```

在项目根目录运行 `./scripts/Start-LocalNginx.ps1`，将同时提供 8081 发布快照与 8082 生成目录预览。目录默认读取 `index.html`，不带尾部斜杠时由 Nginx 重定向到目录地址；前端预览 URL 保留尾部斜杠，以支持相对资源引用。预览仅匹配生成器使用的 `html_应用ID`、`multi_file_应用ID` 目录，不存在的文件返回真实 HTTP 404。

文本资源按 MIME 类型和 UTF-8 返回，图片等二进制资源原样返回。预览使用 `Cache-Control: no-store`，并关闭 ETag 和基于修改时间的条件响应，后续生成重新读取 HTML、CSS 和 JS。目录列表关闭，隐藏路径及应用目录格式之外的路径不可访问。

Nginx 预览入口允许无凭据跨域 GET / HEAD / OPTIONS，以支持前端预览探测和沙箱内模块脚本的 `Origin: null` 请求；平台 API 采用 CORS 白名单。前端探测使用 `credentials: 'omit'`，独立配置 `VITE_PREVIEW_BASE_URL`，不再使用 `/api/static/`。预览响应包含 CSP `sandbox`，新窗口预览也保持隔离。原 `StaticResourceController` 和对应测试已移除，资源行为改由真实 Nginx HTTP 测试覆盖。

## 验证

本地部署、Nginx 配置及完整联调方法见 [本地部署说明](local-deployment.md)。

Controller 负责接收 HTTP 参数、获取当前登录用户、调用业务方法和包装响应；
名称和分页校验、用户查询范围、归属校验、管理员角色校验、数据更新及 VO 分页组装统一由
`AppServiceImpl` 执行。Service 接收登录用户对象，不依赖 HTTP 请求。

`AppControllerTests` 使用 MockMvc、真实权限切面、MyBatis-Flex Mapper 和 H2 内存数据库，
覆盖应用管理和生成接口、登录和角色限制、归属校验、字段越权、分页边界、筛选、排序及逻辑删除，
并验证绕过 Controller 直接调用 Service 时仍执行权限、名称和列表范围校验，
以及生成接口的 SSE 编码、初始化提示词、错误事件和并发占用释放。
`AiCodeGeneratorFacadeAppTests` 使用模拟模型响应，验证按应用 id 保存、目录复用、上下文隔离和失败时保留原文件。
`scripts/Test-LocalPreview.ps1` 对真实 Nginx 进行 HTTP 检查，覆盖目录首页、单文件模式、CSS/JS/图片、HEAD、UTF-8、缓存刷新、跨域、缺失资源和只读访问，并清理测试文件。前端真实后端联调测试同时验证 AI 生成后自动展示 Nginx 预览及 JavaScript 交互。

```powershell
.\mvnw.cmd -Dtest=AppControllerTests,AiCodeGeneratorFacadeAppTests,UserServiceLoginStateTests,CodeParserTest,MultiFileStreamSaveTest test
.\scripts\Test-LocalPreview.ps1
```
