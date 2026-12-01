#requires -Version 7.0
[CmdletBinding()]
param(
    [string]$PreviewBaseUrl = 'http://127.0.0.1:8082',
    [string]$PreviewRoot
)

$ErrorActionPreference = 'Stop'
$workspaceRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
if (-not $PreviewRoot) {
    $stateFile = Join-Path $workspaceRoot 'tmp/nginx-local/state.json'
    if (Test-Path -LiteralPath $stateFile) { $PreviewRoot = (Get-Content -Raw -LiteralPath $stateFile | ConvertFrom-Json).previewRoot }
}
if (-not $PreviewRoot) { $PreviewRoot = Join-Path $workspaceRoot 'tmp/code_output' }
$outputRoot = [IO.Path]::GetFullPath($PreviewRoot).TrimEnd([IO.Path]::DirectorySeparatorChar)
$fixtureId = [DateTime]::UtcNow.Ticks.ToString()
$appDirectory = 'multi_file_' + $fixtureId
$singleDirectory = 'html_' + $fixtureId
$fixturePaths = @($appDirectory, $singleDirectory) | ForEach-Object {
    $resolved = [IO.Path]::GetFullPath((Join-Path $outputRoot $_))
    if (-not $resolved.StartsWith($outputRoot + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
        throw 'Preview test fixture must stay inside the configured generated directory.'
    }
    if (Test-Path -LiteralPath $resolved) { throw "Preview test fixture already exists: $resolved" }
    $resolved
}
$utf8 = [Text.UTF8Encoding]::new($false)
$previewChecks = 0

function Assert-Preview {
    param([bool]$Condition, [string]$Description)
    if (-not $Condition) { throw "Preview check failed: $Description" }
    $script:previewChecks++
}
function Get-Preview {
    param([string]$Path, [string]$Method = 'Get', [hashtable]$Headers = @{})
    Invoke-WebRequest -Uri ($PreviewBaseUrl.TrimEnd('/') + '/' + $Path.TrimStart('/')) -Method $Method -Headers $Headers -SkipHttpErrorCheck -TimeoutSec 10
}

try {
    foreach ($fixturePath in $fixturePaths) { New-Item -ItemType Directory -Path $fixturePath | Out-Null }
    $assetsPath = Join-Path $fixturePaths[0] 'assets'
    New-Item -ItemType Directory -Path $assetsPath | Out-Null
    $html = '<!doctype html><html lang="zh-CN"><meta charset="UTF-8"><link rel="stylesheet" href="./style.css"><h1>预览中文第一版</h1><script src="./script.js"></script></html>'
    [IO.File]::WriteAllText((Join-Path $fixturePaths[0] 'index.html'), $html, $utf8)
    [IO.File]::WriteAllText((Join-Path $fixturePaths[1] 'index.html'), $html, $utf8)
    $cssContent = "/* 中文样式 */`nbody { color: #112233; }"
    [IO.File]::WriteAllText((Join-Path $fixturePaths[0] 'style.css'), $cssContent, $utf8)
    [IO.File]::WriteAllText((Join-Path $fixturePaths[0] 'script.js'), "document.title = '脚本已加载';", $utf8)
    [IO.File]::WriteAllText((Join-Path $assetsPath 'logo.svg'), '<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><rect width="10" height="10" fill="blue"/></svg>', $utf8)
    [IO.File]::WriteAllText((Join-Path $fixturePaths[0] '.env'), 'not-public', $utf8)

    foreach ($path in @("$appDirectory/", "$appDirectory/index.html", $appDirectory, "$singleDirectory/")) {
        $response = Get-Preview $path
        Assert-Preview ($response.StatusCode -eq 200 -and $response.Content.StartsWith($html)) "directory index and UTF-8: $path"
        Assert-Preview ($response.Content.Contains('byu:preview-editor:connect')) "visual editor bridge: $path"
        Assert-Preview (([string]$response.Headers['Content-Type']).Contains('text/html') -and ([string]$response.Headers['Content-Type']).Contains('utf-8')) "HTML MIME and charset: $path"
    }
    Assert-Preview (([string]$response.Headers['Server']).StartsWith('nginx/')) 'files are served directly by Nginx'
    Assert-Preview (([string]$response.Headers['Cache-Control']).Contains('no-store')) 'preview cache disabled'
    Assert-Preview (([string]$response.Headers['Content-Security-Policy']).Contains('sandbox')) 'preview document sandbox'
    Assert-Preview (([string]$response.Headers['X-Content-Type-Options']) -eq 'nosniff') 'MIME sniffing disabled'

    $css = Get-Preview "$appDirectory/style.css"
    Assert-Preview ($css.StatusCode -eq 200 -and ([string]$css.Headers['Content-Type']).Contains('text/css') -and ([string]$css.Headers['Content-Type']).Contains('charset=utf-8') -and $css.Content -eq $cssContent) 'CSS response, MIME and UTF-8'
    $js = Get-Preview "$appDirectory/script.js"
    Assert-Preview ($js.StatusCode -eq 200 -and ([string]$js.Headers['Content-Type']).Contains('javascript') -and $js.Content -eq "document.title = '脚本已加载';") 'JavaScript response and UTF-8'
    $image = Get-Preview "$appDirectory/assets/logo.svg"
    Assert-Preview ($image.StatusCode -eq 200 -and ([string]$image.Headers['Content-Type']).Contains('image/svg+xml')) 'nested image assets'
    $head = Get-Preview "$appDirectory/" -Method Head
    Assert-Preview ($head.StatusCode -eq 200 -and -not $head.Content) 'HEAD returns headers only'
    foreach ($origin in @('http://127.0.0.1:5173', 'null')) {
        $crossOrigin = Get-Preview "$appDirectory/script.js" -Headers @{ Origin = $origin }
        Assert-Preview ($crossOrigin.StatusCode -eq 200 -and ([string]$crossOrigin.Headers['Access-Control-Allow-Origin']) -eq '*' -and -not $crossOrigin.Headers.ContainsKey('Access-Control-Allow-Credentials')) "credential-free CORS: $origin"
    }
    $preflight = Get-Preview "$appDirectory/script.js" -Method Options -Headers @{ Origin = 'null'; 'Access-Control-Request-Method' = 'GET' }
    Assert-Preview ($preflight.StatusCode -eq 204) 'CORS preflight'
    $post = Get-Preview "$appDirectory/index.html" -Method Post
    Assert-Preview ($post.StatusCode -eq 405) 'read-only preview'
    foreach ($path in @('', '__preview-editor.html', "$appDirectory/missing.js", "$appDirectory/.env", "$appDirectory/%2eenv", 'unknown_123/index.html', 'html_0/', "$appDirectory/../../application-local.yml")) {
        $missing = Get-Preview $path
        Assert-Preview ($missing.StatusCode -eq 404) "missing or disallowed resource: $path"
    }
    [IO.File]::WriteAllText((Join-Path $fixturePaths[0] 'index.html'), $html.Replace('第一版', '第二版'), $utf8)
    $updated = Get-Preview "$appDirectory/" -Headers @{ 'If-Modified-Since' = 'Wed, 01 Jan 2031 00:00:00 GMT' }
    Assert-Preview ($updated.StatusCode -eq 200 -and $updated.Content.Contains('第二版')) 'same-size HTML edits bypass stale conditional responses'
    [IO.File]::WriteAllText((Join-Path $fixturePaths[0] 'style.css'), $cssContent.Replace('#112233', '#445566'), $utf8)
    $updatedCss = Get-Preview "$appDirectory/style.css"
    Assert-Preview ($updatedCss.Content.Contains('#445566') -and ([string]$updatedCss.Headers['Cache-Control']).Contains('no-store')) 'CSS updates read from generated directory'
    @{ checks = $previewChecks; result = 'passed'; previewBaseUrl = $PreviewBaseUrl; server = 'nginx'; fixtures = 'removed after verification' } | ConvertTo-Json
} finally {
    # 只删除本次独占目录中的固定测试文件，不递归删除、不修改已有应用。
    foreach ($fixturePath in $fixturePaths) {
        foreach ($filename in @('index.html', 'style.css', 'script.js', '.env', 'assets/logo.svg')) {
            $filePath = Join-Path $fixturePath $filename
            if (Test-Path -LiteralPath $filePath -PathType Leaf) { Remove-Item -LiteralPath $filePath }
        }
        $assetDirectory = Join-Path $fixturePath 'assets'
        if (Test-Path -LiteralPath $assetDirectory) { Remove-Item -LiteralPath $assetDirectory }
        if (Test-Path -LiteralPath $fixturePath) { Remove-Item -LiteralPath $fixturePath }
    }
}
