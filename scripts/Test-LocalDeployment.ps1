#requires -Version 7.0
[CmdletBinding()]
param(
    [string]$ApiBaseUrl = 'http://127.0.0.1:8123/api',
    [string]$PreviewBaseUrl = 'http://127.0.0.1:8082'
)

$ErrorActionPreference = 'Stop'
$workspaceRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$runtimeRoot = Join-Path $workspaceRoot 'tmp/deployment-local'
New-Item -ItemType Directory -Path $runtimeRoot -Force | Out-Null
$session = [Microsoft.PowerShell.Commands.WebRequestSession]::new()
$account = 'deploy_smoke_' + [guid]::NewGuid().ToString('N').Substring(0, 12)
$password = [guid]::NewGuid().ToString('N') + '!aA1'
$utf8 = [Text.UTF8Encoding]::new($false)

function Invoke-DeploymentApi {
    param([string]$Route, [hashtable]$Body)
    $json = $Body | ConvertTo-Json -Compress
    $response = Invoke-RestMethod -Uri ($ApiBaseUrl.TrimEnd('/') + $Route) -Method Post -WebSession $session -ContentType 'application/json;charset=UTF-8' -Body ([Text.Encoding]::UTF8.GetBytes($json))
    if ($response.code -ne 0) {
        throw "API $Route failed: code=$($response.code), message=$($response.message)"
    }
    return $response.data
}

Invoke-DeploymentApi '/user/register' @{ userAccount = $account; userPassword = $password; checkPassword = $password } | Out-Null
Invoke-DeploymentApi '/user/login' @{ userAccount = $account; userPassword = $password } | Out-Null
$appId = [string](Invoke-DeploymentApi '/app/add' @{ initPrompt = '本地部署链路验证网站' })
if ($appId -notmatch '^\d+$') { throw 'API returned an invalid application id.' }
$app = Invoke-DeploymentApi "/app/get/vo?id=$appId" @{}
$isVue = $app.codeGenType -eq 'vue_project'
if ($app.codeGenType -notin @('multi_file', 'html', 'vue_project')) { throw 'Unsupported fixture application type.' }
$outputRoot = [IO.Path]::GetFullPath((Join-Path $workspaceRoot 'tmp/code_output'))
$source = [IO.Path]::GetFullPath((Join-Path $outputRoot "$($app.codeGenType)_$appId"))
if (-not $source.StartsWith($outputRoot + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
    throw 'The generated source path is outside the workspace output root.'
}
New-Item -ItemType Directory -Path $source -Force | Out-Null

# 使用明确标识的测试产物验证部署，不调用外部 AI。
$html = @'
<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>应用部署验证</title>
  <link rel="stylesheet" href="./style.css">
</head>
<body>
  <main>
    <p class="label">BYU AI CODE MOTHER</p>
    <h1>网站部署成功</h1>
    <p id="version">版本一</p>
    <p id="status">正在加载 JavaScript...</p>
    <button id="demo-button">点击验证交互</button>
  </main>
  <script src="./script.js"></script>
</body>
</html>
'@
$css = 'body{margin:0;background:#edf2f7;color:#172b4d;font:18px/1.7 system-ui}main{max-width:720px;margin:12vh auto;padding:40px;background:white;border-radius:20px}.label{color:#2563eb;letter-spacing:2px}button{padding:12px 22px;background:#2563eb;color:white;border:0;border-radius:8px;cursor:pointer}'
$javascript = "document.getElementById('status').textContent='JavaScript 已加载';document.getElementById('demo-button').onclick=()=>{document.getElementById('status').textContent='交互验证成功';};"
if ($isVue) {
    $html = $html.Replace('<link rel="stylesheet" href="./style.css">', '').Replace('<script src="./script.js">', '<script type="module" src="./script.js">')
    $javascript = @'
import { createApp } from 'vue'
import App from './src/App.vue'
import './style.css'
createApp(App).mount('#status')
document.getElementById('demo-button').onclick = () => {
  document.getElementById('status').textContent = '交互验证成功'
}
'@
    $package = '{"name":"byu-vue-deployment-check","private":true,"type":"module","scripts":{"build":"vite build"},"dependencies":{"vue":"3.5.17"},"devDependencies":{"vite":"7.0.0","@vitejs/plugin-vue":"6.0.0"}}'
    $viteConfig = "import { defineConfig } from 'vite'; import vue from '@vitejs/plugin-vue'; export default defineConfig({ base: './', plugins: [vue()] });"
    New-Item -ItemType Directory -Path (Join-Path $source 'src') | Out-Null
    [IO.File]::WriteAllText((Join-Path $source 'package.json'), $package, $utf8)
    [IO.File]::WriteAllText((Join-Path $source 'vite.config.js'), $viteConfig, $utf8)
    [IO.File]::WriteAllText((Join-Path $source 'src/App.vue'), '<template><span>JavaScript 已加载</span></template>', $utf8)
}
[IO.File]::WriteAllText((Join-Path $source 'index.html'), $html, $utf8)
[IO.File]::WriteAllText((Join-Path $source 'style.css'), $css, $utf8)
[IO.File]::WriteAllText((Join-Path $source 'script.js'), $javascript, $utf8)

$first = Invoke-DeploymentApi '/app/deploy' @{ appId = $appId }
$site = Invoke-WebRequest -Uri $first
if ($site.StatusCode -ne 200 -or -not $site.Content.Contains('版本一')) { throw 'Published HTML could not be verified.' }
$cssPath = 'style.css'
$jsPath = 'script.js'
$previewUrl = $null
if ($isVue) {
    $cssPath = [regex]::Match($site.Content, 'href="(\./assets/[^"/]+\.css)"').Groups[1].Value
    $jsPath = [regex]::Match($site.Content, 'src="(\./assets/[^"/]+\.js)"').Groups[1].Value
    if (!$cssPath -or !$jsPath) { throw 'Vite did not emit relative asset URLs.' }
    $previewUrl = $PreviewBaseUrl.TrimEnd('/') + "/vue_project_$appId/dist/index.html"
    if (-not (Invoke-WebRequest -Uri $previewUrl).Content.Contains('版本一')) { throw 'Built Vue preview could not be verified.' }
    foreach ($privateUrl in @([uri]::new([uri]$first, 'package.json'), [uri]::new([uri]$previewUrl, '../src/App.vue'))) {
        if ((Invoke-WebRequest -Uri $privateUrl -SkipHttpErrorCheck).StatusCode -ne 404) { throw 'Vue source is publicly accessible.' }
    }
}
$cssResponse = Invoke-WebRequest -Uri ([uri]::new([uri]$first, $cssPath))
$jsResponse = Invoke-WebRequest -Uri ([uri]::new([uri]$first, $jsPath))
if (-not ([string]$cssResponse.Headers['Content-Type']).Contains('text/css') -or (!$isVue -and $cssResponse.Content -ne $css)) {
    throw 'CSS content or MIME type is incorrect.'
}
if (-not ([string]$jsResponse.Headers['Content-Type']).Contains('javascript') -or (!$isVue -and $jsResponse.Content -ne $javascript)) {
    throw 'JavaScript content or MIME type is incorrect.'
}

[IO.File]::WriteAllText((Join-Path $source 'index.html'), $html.Replace('版本一', '版本二'), $utf8)
if (-not (Invoke-WebRequest -Uri $first).Content.Contains('版本一')) {
    throw 'Editing source files must not change the published site.'
}
$second = Invoke-DeploymentApi '/app/deploy' @{ appId = $appId }
if ($second -ne $first) {
    throw 'Redeployment changed the stable site URL.'
}
if (-not (Invoke-WebRequest -Uri $second).Content.Contains('版本二')) { throw 'Redeployment did not update the site.' }
$details = Invoke-DeploymentApi "/app/get/vo?id=$appId" @{}
if ($details.deployUrl -ne $second -or $details.deployKey -notmatch '^[a-zA-Z0-9]{6}$' -or !$details.deployedTime) {
    throw 'App details did not return the expected deployment metadata.'
}

# 测试账号由本脚本创建；凭据仅写入被 Git 忽略的本地文件，不输出到终端。
@{ userAccount = $account; userPassword = $password; apiBaseUrl = $ApiBaseUrl } |
    ConvertTo-Json | Set-Content -LiteralPath (Join-Path $runtimeRoot 'credentials.json') -Encoding utf8
$result = @{
    appId = $appId
    deployKey = $details.deployKey
    deployUrl = $second
    previewUrl = $previewUrl
    html = '200 OK'
    css = '200 OK, text/css'
    javascript = '200 OK, JavaScript MIME'
    redeployment = 'stable URL, snapshot updated'
}
$result | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $runtimeRoot 'result.json') -Encoding utf8
$result | ConvertTo-Json
