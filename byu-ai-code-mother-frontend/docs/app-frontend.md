# 应用模块前端

基于项目现有 Vue 3、TypeScript、Ant Design Vue、Pinia 和 Vue Router 实现，复用 `src/api` 中的接口及登录、权限、错误处理机制。

## 页面与入口

| 路径                       | 功能                                                 | 权限                           |
| -------------------------- | ---------------------------------------------------- | ------------------------------ |
| `/`                        | 提示词创建应用、我的应用、精选应用、独立搜索和分页   | 首页公开；应用列表需登录       |
| `/app/chat/:id`            | 应用详情、流式对话、网页预览、部署与部署链接         | 登录可查看，创建者可生成及部署 |
| `/app/edit/:id`            | 修改应用名称；管理员额外修改封面和优先级             | 创建者或管理员                 |
| `/admin/appManage`         | 完整字段筛选、自定义分页数量、详情、编辑、删除、精选 | 管理员                         |
| `/admin/chatHistoryManage` | 按应用、用户和消息类型筛选，分页查看完整消息         | 管理员                         |

应用管理菜单自动按路由权限显示。管理员的“编辑”在新标签页打开；普通用户的修改请求只提交 `id`、`appName`。管理员设置 `priority: 99` 后进入精选列表，也可以在编辑页修改为其他值以取消精选。

两个首页列表分别维护搜索词、页码和数量，提供 6 / 12 / 20 条选项；管理员可直接输入任意正整数作为每页数量。应用及用户 ID 全程保留字符串，避免 int64 精度丢失。

## 后端地址

本地使用 `localhost` 打开前端时，默认 API 为 `http://localhost:8123/api`；使用 `127.0.0.1` 打开时自动使用 `http://127.0.0.1:8123/api`，避免主机混用导致登录 Cookie 无法发送。普通请求、SSE 使用 `VITE_API_BASE_URL`；生成文件预览使用独立的 `VITE_PREVIEW_BASE_URL`，本地默认同主机的 8082 端口。可复制 `.env.example` 为 `.env.local` 后分别修改，环境变量变更后需重启开发服务。

开发前端使用默认 5173 端口；被占用时 Vite 会自动选择其他端口，请以终端输出的地址为准。本地后端 CORS 白名单包含 localhost/127.0.0.1 的 5173、5174；若使用其他端口，请相应配置后端白名单。接口请求携带登录 Cookie。

## 生成、预览和部署

创建成功后进入 `/app/chat/:id`。应用创建者首次进入没有对话历史及已保存源码的应用时，页面自动发起初始生成。初始请求省略 `message`，由后端使用应用保存的 `initPrompt` 并校验空历史，避免重复初始化。

SSE 使用 `fetch` 和 `ReadableStream`，按照后端协议拼接 `data: {"d":"片段"}`，保留所有空格、换行及 UTF-8 内容。收到 `event: done` 后刷新预览。离开页面时关闭当前连接，服务端继续生成。重新打开时从历史加载已完成的回复，或重新连接仍在运行的任务。点击停止会请求服务端取消指定的一轮生成。

AI 回复中的围栏代码块使用 highlight.js 显示语法高亮，提供语言标签和单块代码复制。支持 HTML、CSS、JavaScript、TypeScript、JSON、Bash 及常见别名；未标注语言时自动识别，未知语言按纯文本显示。流式生成时无需等待闭合围栏即可高亮，保留源码缩进和换行，长行在代码块内横向滚动。正文和代码中的 HTML 均作为文本展示。

创建者和管理员进入对话页时从服务端加载最新 10 条消息，按创建时间升序展示。点击消息上方的“加载更多”，使用上一页的游标获取更早的记录，并插入已加载消息之前。对话管理页使用页码分页，每页最多 100 条。

生成目录由 Nginx 直接提供 HTTP 访问，预览不经过 Java 后端：

```text
http://127.0.0.1:8082/{codeGenType}_{appId}/
```

进入应用时，如果已有至少两条历史消息、已完成的 AI 回复或部署记录，页面使用 GET 检查并加载可用的预览文件。普通用户查看他人的应用时，页面直接检查公开的预览文件。生成成功后同样会自动加载预览，支持桌面、手机尺寸、刷新和新窗口打开。预览 iframe 运行脚本时保持沙箱隔离。

在后端项目根目录运行 `./scripts/Start-LocalNginx.ps1`，会同时启动已发布站点的 8081 端口和生成目录预览的 8082 端口。Nginx 将 `tmp/code_output/{类型}_{应用ID}/` 作为网站目录，默认返回 `index.html`，支持 CSS、JS、图片等相对路径资源。文本按 UTF-8 返回，预览资源使用 `no-store`，后续生成不会沿用旧样式、旧脚本缓存。`StaticResourceController` 及其静态资源专用 CORS 已移除。

静态预览不依赖登录会话，前端探测使用 `credentials: 'omit'`。Nginx 允许无凭据跨域，支持 iframe 沙箱中来源为 `null` 的脚本模块请求；平台 API 使用来源白名单及登录校验。预览响应自身也包含 CSP 沙箱，新窗口打开时同样保持隔离。8081 提供的部署快照与 8082 的实时生成文件分别存储和访问。

预览服务通过 Nginx 的 `http_addition_module` 把 `deploy/nginx/preview-editor.html` 附加到预览 HTML 响应。更新代码后重新运行 `./scripts/Start-LocalNginx.ps1` 以加载脚本和配置。应用创建者可以在对话输入区点击「可视化编辑」，再从网页预览选择元素。

预览可用状态与代码生成成功状态分别维护；代码已成功保存但预览不可用时仍可部署。部署调用 `/app/deploy`，使用返回的 `deployUrl` 展示、复制和访问，不自行拼接发布地址。

Vue 应用已保存源码后，创建者可以在对话页点击「重新构建」。构建失败提示也提供同一操作。重建调用 `POST /app/rebuild?appId=…`，成功后自动打开最新预览，全程跳过 AI 生成。

## 验证

```sh
npm test
npm run type-check
npx eslint src --no-fix
npm run build
npx playwright install chromium
npm run test:e2e
```

单元测试覆盖 SSE 字节边界、中文、换行、心跳、结束事件、不完整事件和连接清理。浏览器测试使用隔离的模拟接口，覆盖创建、生成、停止、错误重试、预览、部署、权限、列表搜索分页、管理操作及移动端布局，不修改真实后端数据，也不调用实际 AI 服务。

浏览器测试在 5174 端口自动启动 Vite；接口被测试拦截，不需要为测试修改真实后端 CORS。若环境已安装 Chromium，可通过 `PLAYWRIGHT_CHROMIUM_EXECUTABLE_PATH` 指定可执行文件以跳过浏览器下载。

### 真实后端生成与预览联调

另提供单独运行的 `npm run test:integration`，连接本地 8123 后端、5173 前端及 8082 Nginx 预览服务，不拦截请求，会调用配置的真实 AI 模型并创建一个新的验证应用。运行前先在后端项目目录执行 `./scripts/Start-LocalNginx.ps1`。

通过 `PREVIEW_TEST_CREDENTIALS` 指定本地 JSON 文件，内容为测试账号的 `userAccount` 和 `userPassword`；凭据文件应放在 Git 忽略的 `tmp` 目录，不提交到仓库。例如在 PowerShell 中：

```powershell
$env:PREVIEW_TEST_CREDENTIALS = 'E:\code\byu-ai-code-mother\tmp\deployment-local\credentials.json'
npm run test:integration
```

需要与日常开发服务分别运行时，可设置 `PREVIEW_TEST_FRONTEND_PORT` 指定测试前端端口，并通过 `VITE_API_BASE_URL`、`VITE_PREVIEW_BASE_URL` 指向待验证的后端与 Nginx；测试后端的 CORS 白名单应包含该前端地址。

测试从登录、首页创建、真实 SSE 生成一直检查到自动预览，验证资源响应来自 Nginx、中文标题、外部 CSS 的实际背景色、外部 JavaScript 的按钮交互，以及刷新页面后再次加载。截图和资源状态保存到 `test-results/preview-integration.png`、`test-results/preview-integration-result.json`。验证应用保留以便人工查看。后端目录的 `./scripts/Test-LocalPreview.ps1` 提供不调用 AI 的独立 Nginx HTTP 校验，并自动清理本次测试文件。
