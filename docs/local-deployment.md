# 本地应用部署

生成完成后调用部署接口，Service 将生成目录复制到发布目录，Nginx 从发布目录提供网站访问。
支持 HTML 单文件、HTML/CSS/JavaScript 多文件和 Vue 工程模式。Vue 工程使用 Docker 的 `node:22-bookworm-slim` 镜像安装 npm 依赖并构建，生成和部署时需保持 Docker Desktop 运行。构建在独立临时目录中执行，生成 `dist/index.html` 后才替换预览产物。

Vue 构建复用 Docker 中的 npm 下载缓存，每轮使用独立的 `node_modules` 卷。可以在 `.env` 设置 `APP_VUE_NPM_REGISTRY`，用本机可访问的 npm 源安装缺失依赖。编译仍在禁用网络的容器中完成。

## 应用封面截图的浏览器

发布成功后，后端异步启动自己的无头 Chrome 截图。默认由 Selenium Manager 解析浏览器与驱动。服务器如果限制运行时下载，可以随部署安装同一发行版本的 Chrome 和 ChromeDriver，在后端环境或项目根目录的 `.env` 中设置 `APP_SCREENSHOT_CHROME_BINARY` 和 `APP_SCREENSHOT_CHROMEDRIVER`，两项均填写可执行文件的绝对路径。后端容器内运行时使用容器内路径，Chrome 以支持浏览器沙盒的非 root 用户运行。

修改配置后重启后端并重新发布应用。封面生成失败时，发布结果和已有封面仍可访问。

## 1. 启动后端

在项目根目录将 `.env.example` 复制为 `.env`，填写 `BYU_MYSQL_PASSWORD` 和 `BYU_REDIS_PASSWORD`，再启动数据库容器。

```powershell
docker compose up -d --wait
```

本机 MySQL 使用 `127.0.0.1:3312` 和应用账号 `byu_app`，Redis 使用 `127.0.0.1:6379`。Spring Boot 从同一个 `.env` 读取端口和密码。请让 IDEA 的工作目录指向项目根目录，并移除旧的 `application-local.yml` 数据源覆盖。Compose 首次启动时创建 MySQL 表。MySQL 和 Redis 使用各自的持久化卷，Redis 开启 AOF。

登录会话由 Spring Session 存在 Redis 的 `byu:session` 命名空间。默认空闲 30 分钟过期，访问需要登录的接口会刷新有效期，退出登录会立即删除会话。可在 `.env` 中设置 `BYU_SESSION_TIMEOUT`（例如 `45m`）并重启后端来调整新会话的有效期。首次切换到 Redis 会话后，原有登录需要重新登录。

在项目根目录使用 JDK 21 启动应用：

```powershell
$env:JAVA_HOME = 'E:/develop/jdk21'
.\mvnw.cmd spring-boot:run
```

默认 API 地址为 `http://127.0.0.1:8123/api`。也可以直接在 IDEA 运行主类。
已运行的旧后端需要重启后才能使用新增部署接口。

当前本机 Maven 依赖仓库由 IDEA 指定了单独的 settings.xml；命令行需要同样配置时可执行：

```powershell
.\mvnw.cmd -s 'E:/develop/apache-maven-3.9.4-bin/apache-maven-3.9.4/conf/settings.xml' spring-boot:run
```

如果 8123 已被其他实例占用，可以用其他端口启动打包后的新版本：

```powershell
.\mvnw.cmd -DskipTests package
& "$env:JAVA_HOME/bin/java.exe" -jar './target/byu-ai-code-mother-0.0.1-SNAPSHOT.jar' --server.port=18123 --server.address=127.0.0.1
```

此时 API 地址为 `http://127.0.0.1:18123/api`，前端请求部署接口也需要使用对应端口。

## 2. 启动 Nginx

配置模板位于 `deploy/nginx/nginx.conf.template`。运行脚本会替换发布目录、生成目录及各自端口，生成本机可直接运行的配置。一个 Nginx 实例同时提供已部署站点和实时生成预览。

```powershell
.\scripts\Start-LocalNginx.ps1 -NginxHome 'E:/develop/nginx-1.22.0-web'
```

本机脚本可以自动找到上述安装位置，后续可直接运行：

```powershell
.\scripts\Start-LocalNginx.ps1
.\scripts\Start-LocalNginx.ps1 -Action test
.\scripts\Start-LocalNginx.ps1 -Action stop
```

重复执行启动命令会重新生成配置并平滑 reload 本项目的 Nginx。脚本会先检查配置，拒绝占用其他程序的端口，
并通过独立的 prefix 与 PID 管理本项目进程。后台启动使用隐藏窗口。
若 PowerShell 执行策略阻止脚本，可只对本次进程使用：

```powershell
pwsh -NoProfile -ExecutionPolicy Bypass -File '.\scripts\Start-LocalNginx.ps1'
```

默认配置对应关系：

| 项目 | 值 |
| --- | --- |
| 网站服务 | `http://127.0.0.1:8081`，仅监听本机回环地址 |
| 发布目录 | 项目根目录下的 `tmp/code_deploy` |
| 生成预览 | `http://127.0.0.1:8082/{codeGenType}_{appId}/`，仅监听本机回环地址 |
| Vue 工程预览 | `http://127.0.0.1:8082/vue_project_{appId}/dist/index.html` |
| 生成目录 | 项目根目录下的 `tmp/code_output` |
| 运行配置 | `tmp/nginx-local/conf/nginx.conf` |
| Nginx 日志 | `tmp/nginx-local/logs` |

Nginx 使用 `index index.html` 提供首页，正确加载 HTML/CSS/JS 的 MIME 类型；文件不存在返回 404。
隐藏目录和临时备份不能访问，目录列表关闭。固定地址采用重新验证缓存，并关闭基于秒级时间和文件长度的条件响应，
避免快速部署同长度文件时出现旧内容。

8082 预览入口直接读取生成目录，无需调用部署接口，也不经过 Java 静态资源 Controller。该入口使用 `no-store`，允许无凭据 CORS，并为预览文档设置 CSP 沙箱。前端通过 `VITE_PREVIEW_BASE_URL` 配置预览根地址；默认 `http://localhost:8082` 或 `http://127.0.0.1:8082`，跟随本地前端主机。后端 API 仍使用 `VITE_API_BASE_URL`。原 `/api/static/` 路径已移除。

自定义端口或目录时，需要同步设置后端与 Nginx：

```powershell
$env:APP_DEPLOY_ROOT = 'E:/code/byu-ai-code-mother/tmp/custom-publish'
$env:APP_DEPLOY_BASE_URL = 'http://127.0.0.1:8083'
# 在此环境中重新启动后端，再启动对应静态服务：
.\scripts\Start-LocalNginx.ps1 -Port 8083 -PublishRoot $env:APP_DEPLOY_ROOT -PreviewPort 8082
```

发布目录不能与生成目录重叠。默认生成目录仍为 `tmp/code_output`，保持与现有生成器一致。
可使用 `-PreviewPort` 和 `-PreviewRoot` 指定预览监听端口及后端实际写入的生成目录，并同步调整前端 `VITE_PREVIEW_BASE_URL`。发布和预览端口必须不同；脚本会记录两套配置，重复执行时沿用，并拒绝占用其他程序的端口。

## 3. 调用部署接口

用户登录且生成目录存在时可以调用部署接口。前端沿用登录 Cookie：

```http
POST /api/app/deploy
Content-Type: application/json

{"appId":"应用id"}
```

成功返回：

```json
{
  "code": 0,
  "data": "http://127.0.0.1:8081/部署标识/",
  "message": "ok"
}
```

只允许应用创建者部署。客户端只提交 appId，目录、部署标识、代码类型都由服务端确定。
不存在、已删除、尚无生成目录、正在生成或部署的应用会被拒绝。
首次部署生成 6 位字母数字标识。应用详情返回 `deployKey`、`deployedTime` 和当前发布地址 `deployUrl`。

前端可以按以下方式调用（apiBase 根据实际运行端口配置）：

```javascript
const response = await fetch(`${apiBase}/app/deploy`, {
  method: 'POST',
  credentials: 'include',
  headers: { 'Content-Type': 'application/json' },
  body: JSON.stringify({ appId }),
})
const result = await response.json()
if (result.code === 0) {
  // 显示链接与“复制链接”按钮，用户点击链接打开网站。
  deployUrl.value = result.data
}
```

`appId` 保留字符串，避免 JavaScript 精度丢失。站点地址保留末尾 `/`，资源使用 `./style.css`、`./script.js` 等相对引用。

## 4. 发布流程

`AppServiceImpl.deployApp` 内部执行：

1. 校验当前用户与应用归属，获取与生成流程共用的 appId 互斥。
2. 检查生成目录。Vue 工程按第 7 期流程重新构建，选择其中的 `dist` 作为发布源。
3. 使用 `FileUtil.copyContent` 把发布源复制到 `deployKey` 对应的目录，更新数据库中的 `deployKey` 和 `deployedTime`，返回访问地址。

重复部署复用标识和网址，覆盖同名文件。数据库更新失败会返回错误，已经复制的文件留在原处。
发布目录由 Nginx 提供访问。删除应用记录后，已复制的发布文件仍保留在磁盘上。

## 5. 一键验证真实 HTTP 链路

后端和 Nginx 启动后运行：

```powershell
.\scripts\Test-LocalDeployment.ps1
# 不调用模型、不创建数据库记录的预览 HTTP 检查：
.\scripts\Test-LocalPreview.ps1
# 后端使用临时联调端口时：
.\scripts\Test-LocalDeployment.ps1 -ApiBaseUrl 'http://127.0.0.1:18123/api'
```

脚本会注册一个独立测试账号，按当前默认应用类型写入本地 Vue 或 HTML 测试工程，随后调用真实部署接口。
验证构建后的 Vue 预览、发布资源的 MIME 类型、编辑与发布隔离，以及重复部署地址稳定且内容更新。
该脚本不调用外部 AI。演示网站、应用和测试账号保留以便打开查看；每次运行会创建新的演示应用。

结果记录在 `tmp/deployment-local/result.json`，测试账号凭据保存在同目录的 `credentials.json`，均被 Git 忽略。
本次联调启动的新版本后端 PID 记录在 `tmp/deployment-local/backend.pid`，日志在同目录。
关闭该联调后端前，应核对 PID 对应命令行包含本项目 jar 和 `--server.port=18123`，避免关闭其他进程。

自动化验证：

```powershell
.\mvnw.cmd -Dtest=AppControllerTests,AiCodeGeneratorFacadeAppTests,UserServiceLoginStateTests,CodeParserTest,MultiFileStreamSaveTest test
# 用真实 Docker 构建测试 Vue 工程，模型输出由测试模拟。
.\mvnw.cmd '-Dbyu.vue.integration=true' '-Dtest=AppControllerTests#vueGenerationBuildsPreviewFilesWithTheRealBuilder' test
.\scripts\Test-LocalPreview.ps1
```

## 6. 来源隔离与后续公网部署

平台 CORS 已改为允许来源白名单，默认允许 localhost/127.0.0.1 上的 5173、5174 和 8123。5174 用于默认前端端口被占用时的本地开发。
网站来源 8081 和预览来源 8082 不在平台凭据接口白名单中。前端使用其他端口时，通过 `APP_CORS_ALLOWED_ORIGINS` 配置逗号分隔的可信来源并重启后端。
公开站点不应加入平台凭据接口的 CORS 白名单。

本地链接只适用于当前电脑。公网部署需要将发布目录与 Nginx 放在有公网入口的服务器上，配置独立站点域名与 HTTPS，
并将 `APP_DEPLOY_BASE_URL` 改为对应域名。生成站点域名与平台登录域名分离。
若后端与 Nginx 使用容器，双方必须挂载同一份发布文件，配置中使用各容器可见的目录。
