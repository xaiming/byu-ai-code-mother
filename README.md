# byu-ai-code-mother

一个用自然语言生成网站的 AI 应用平台。登录后输入页面需求，系统会选择生成方式并流式返回结果。你可以在对话工作台里继续修改、预览网站、下载源码，或发布到 Nginx 获取访问链接。

## 主要功能

- **AI 生成与迭代** · 支持 HTML 单文件、HTML/CSS/JavaScript 多文件和 Vue 工程。生成结果通过 SSE 实时返回，多轮对话沿用当前应用的上下文。Vue 模式支持按文件修改和重新构建。
- **预览、编辑与发布** · 在桌面或手机尺寸下预览页面，通过可视化编辑选中元素并提出修改要求。创建者可以下载 ZIP 源码，也可以发布站点，后续发布沿用同一链接。
- **应用与账号管理** · 首页提供「我的应用」和「精选应用」。用户可以修改昵称、简介和头像，管理员可以管理用户、应用、精选和对话记录。
- **会话与监控** · MySQL 保存应用和对话记录，Redis 管理登录会话、对话记忆和精选缓存。Redisson 对每位用户的 AI 生成请求限制为每 60 秒 5 次。Prometheus 和 Grafana 可以查看模型调用量、Token 用量、延迟和错误。

## 技术栈

| 模块 | 技术 |
| --- | --- |
| 后端 | Java 21、Spring Boot 4.1.2、LangChain4j、MyBatis-Flex、Maven Wrapper 3.9.9 |
| 前端 | Vue 3、TypeScript、Vite、Ant Design Vue、Pinia、Vue Router |
| 数据与文件 | MySQL 8、Redis、腾讯云 COS（头像和发布封面） |
| 构建与运行 | Docker Compose、Nginx、Prometheus、Grafana |

## 本地运行（Windows PowerShell）

准备 JDK 21（设置 `JAVA_HOME`）、Node.js 20（20.19 起）或 22（22.13 起）、Docker Desktop，以及含 `http_addition_module` 的 Nginx。Vue 生成、重建和发布也会通过 Docker 构建，运行期间保持 Docker Desktop 开启。

### 1. 配置本地服务

在仓库根目录执行，已有 `.env` 会保留。

```powershell
if (-not (Test-Path -LiteralPath '.env')) { Copy-Item '.env.example' '.env' }
```

在根目录 `.env` 中填写 `BYU_MYSQL_PASSWORD` 和 `BYU_REDIS_PASSWORD`。首次使用新数据卷时，Compose 会通过初始化 SQL 创建表。旧数据库如果仍缺少对话历史表或消息列未扩容，先执行迁移脚本。[数据库迁移](sql/migrations/20261127_chat_history.sql)

```powershell
docker compose up -d --wait
```

将下面的模型和 COS 配置写入 `src/main/resources/application-local.yml`。已有该文件时，合并对应配置即可。在根目录 `.env` 中为引用的变量填入实际值。聊天模型用于判断生成类型，流式模型用于生成代码。当前 Vue 工程的工具调用模型在后端指定为 `deepseek-flash`，对应的 API 地址需要支持该模型及工具调用。

```yaml
langchain4j:
  open-ai:
    chat-model:
      base-url: ${BYU_AI_BASE_URL}
      api-key: ${BYU_AI_API_KEY}
      model-name: ${BYU_AI_CHAT_MODEL}
    streaming-chat-model:
      base-url: ${BYU_AI_BASE_URL}
      api-key: ${BYU_AI_API_KEY}
      model-name: ${BYU_AI_STREAM_MODEL}

cos:
  client:
    host: ${BYU_COS_HOST}
    region: ${BYU_COS_REGION}
    bucket: ${BYU_COS_BUCKET}
    secret-id: ${BYU_COS_SECRET_ID}
    secret-key: ${BYU_COS_SECRET_KEY}
```

`.env` 和 `application-local.yml` 已加入 Git 忽略规则。真实凭据应保存在本地配置或运行环境中。

### 2. 启动后端、Nginx 和前端

分别在三个终端中从仓库根目录执行。将 Nginx 路径替换成包含 `nginx.exe` 的目录。

```powershell
.\mvnw.cmd spring-boot:run
```

```powershell
.\scripts\Start-LocalNginx.ps1 -NginxHome 'C:\nginx'
```

```powershell
Set-Location .\byu-ai-code-mother-frontend
npm ci
npm run dev
```

| 入口 | 默认地址 |
| --- | --- |
| 平台首页 | `http://localhost:5173` |
| 健康检查 | `http://localhost:8123/api/health/` |
| Knife4j 接口文档 | `http://localhost:8123/api/doc.html` |
| 生成预览 | `http://localhost:8082`，具体路径由应用工作台提供 |
| 已发布站点 | `http://127.0.0.1:8081/<deployKey>/` |

打开平台首页，注册并登录，输入提示词创建应用。生成完成后可以在工作台继续修改、查看预览、下载源码或点击「部署」。自定义后端或预览地址时，在前端目录的 `.env.local` 设置 `VITE_API_BASE_URL` 和 `VITE_PREVIEW_BASE_URL`。平台首页和 API 在本地应使用相同的主机名，以便发送登录 Cookie。[前端环境配置示例](byu-ai-code-mother-frontend/.env.example)

## 验证与监控

- **后端测试** · 在仓库根目录运行 `.\mvnw.cmd '-Dtest=CodeParserTest,PromptGuardrailsTest,UserProfileControllerTests' test`。
- **前端测试与构建** · 在前端目录运行 `npm test` 和 `npm run build`。
- **预览联调** · 启动 Nginx 后，在仓库根目录运行 `.\scripts\Test-LocalPreview.ps1`，验证预览 HTTP 链路，无需调用模型。
- **模型监控** · 在根目录 `.env` 填写 `BYU_GRAFANA_ADMIN_PASSWORD`，运行 `docker compose -f compose.monitoring.yaml up -d`。Prometheus 通过 `/api/actuator/prometheus` 采集数据，打开 `http://localhost:3000`，使用 `admin` 和设置的密码登录，再导入模型监控面板。[Grafana 面板配置](deploy/monitoring/grafana/ai-model-dashboard.json)

## 开发文档

- [应用、生成与对话历史接口](docs/app-module.md)
- [前端路由、预览与联调](byu-ai-code-mother-frontend/docs/app-frontend.md)
- [Nginx 配置、本地部署与公网发布](docs/local-deployment.md)
