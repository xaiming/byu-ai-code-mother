# byu-ai-code-mother

Spring Boot 项目，使用 JDK 21 和 Maven Wrapper（Maven 3.9.9）。

生成网站后可调用 `/api/app/deploy` 发布并取得访问地址；本地 Nginx 配置、启动脚本和 HTTP 联调步骤见
[本地应用部署](docs/local-deployment.md)。

## 启动与验证

先确保 `JAVA_HOME` 指向 JDK 21 的安装目录，然后在项目根目录执行：

```powershell
.\mvnw.cmd clean verify
.\mvnw.cmd spring-boot:run
```

看到 `Started ByuAiCodeMotherApplication` 和 `Tomcat started on port 8080` 表示启动成功。
当前项目尚未定义 Controller 或首页，因此访问 `/` 返回 404 属于正常现象。

## IDEA 中运行

1. 将 Project SDK、Maven Importer JDK 和 Maven Runner JRE 设置为 JDK 21。
2. 在 Maven 设置中使用项目的 Maven Wrapper。
3. 修改 Wrapper 版本后，点击 Maven 工具窗口中的 **Reload All Maven Projects**，等待依赖导入完成。
4. 运行 `com.xmz.byuaicodemother.ByuAiCodeMotherApplication` 的 `main` 方法。

本机 IDEA 日志中，使用 Maven 3.10.0 导入此项目时出现了
`No implementation for ArtifactHandlerManager was bound`，随后 Spring 类无法解析。
项目 Wrapper 已改为 Maven 3.9.9；若 IDEA 仍沿用旧的 Maven 导入进程，请关闭并重新打开项目后再重新加载。

若 IDEA 的 Maven 控制台出现 `MavenSimpleConsoleEventsBuffer` 相关内部异常，
可在 Maven Runner 设置中取消“Delegate IDE build/run actions to Maven”，再运行主类。

## 终端找不到 java 或 mvn

本机 PATH 中的 Java、Maven 路径存在多余引号及分隔项。环境变量中的目录应分别填写为
`%JAVA_HOME%\bin` 和 `%MAVEN_HOME%\bin`，不要包含引号或换行，保存后重启终端。
使用项目的 `mvnw.cmd` 不需要全局 `mvn` 命令，但仍需要有效的 `JAVA_HOME`。
