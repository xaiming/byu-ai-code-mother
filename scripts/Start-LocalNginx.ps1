[CmdletBinding()]
param(
    [string]$NginxHome,
    [ValidateRange(1024, 65535)]
    [int]$Port = 8081,
    [string]$PublishRoot,
    [ValidateSet('start', 'stop', 'test')]
    [string]$Action = 'start'
)

$ErrorActionPreference = 'Stop'
$workspaceRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$runtimeRoot = Join-Path $workspaceRoot 'tmp/nginx-local'
$statePath = Join-Path $runtimeRoot 'state.json'
$pidPath = Join-Path $runtimeRoot 'logs/nginx.pid'

if (-not $NginxHome -and (Test-Path -LiteralPath $statePath)) {
    $NginxHome = (Get-Content -LiteralPath $statePath -Raw | ConvertFrom-Json).nginxHome
}
if (-not $NginxHome) {
    foreach ($candidate in @($env:NGINX_HOME, 'E:/develop/nginx-1.22.0-web', 'C:/nginx')) {
        if ($candidate -and (Test-Path -LiteralPath (Join-Path $candidate 'nginx.exe'))) {
            $NginxHome = $candidate
            break
        }
    }
}
if (-not $NginxHome) {
    throw 'Provide -NginxHome with the directory containing nginx.exe.'
}
$nginxExe = (Resolve-Path -LiteralPath (Join-Path $NginxHome 'nginx.exe')).Path
$prefix = $runtimeRoot.Replace('\', '/') + '/'

# 仅管理本项目独立 prefix 下的 Nginx，不接管其他 Nginx 进程。
$ownedProcess = $null
if (Test-Path -LiteralPath $pidPath) {
    $nginxProcessId = 0
    if ([int]::TryParse([IO.File]::ReadAllText($pidPath).Trim(), [ref]$nginxProcessId) -and $nginxProcessId -gt 0) {
        $candidateProcess = Get-CimInstance Win32_Process -Filter "ProcessId = $nginxProcessId"
        if ($candidateProcess -and $candidateProcess.Name -eq 'nginx.exe' -and $candidateProcess.CommandLine -and
            $candidateProcess.CommandLine.Replace('\', '/').Contains($prefix.TrimEnd('/'))) {
            $ownedProcess = $candidateProcess
        }
    }
}

if ($Action -eq 'stop') {
    if (-not $ownedProcess) {
        Write-Output 'Project Nginx is not running.'
        return
    }
    & $nginxExe -p $prefix -c conf/nginx.conf -s quit
    if ($LASTEXITCODE -ne 0) { throw 'Could not stop project Nginx.' }
    Write-Output 'Project Nginx is stopping.'
    return
}

if (-not $PublishRoot) {
    $PublishRoot = Join-Path $workspaceRoot 'tmp/code_deploy'
}
$publishPath = [IO.Path]::GetFullPath($PublishRoot).Replace('\', '/')
if ($publishPath.Contains('$') -or $publishPath.Contains('"') -or $publishPath.Contains([string][char]10) -or $publishPath.Contains([string][char]13)) {
    throw 'The publish path contains unsupported Nginx configuration characters.'
}
foreach ($directory in @($publishPath, "$runtimeRoot/conf", "$runtimeRoot/logs", "$runtimeRoot/temp")) {
    New-Item -ItemType Directory -Path $directory -Force | Out-Null
}
Copy-Item -LiteralPath (Join-Path $NginxHome 'conf/mime.types') -Destination "$runtimeRoot/conf/mime.types" -Force
$template = Get-Content -LiteralPath (Join-Path $workspaceRoot 'deploy/nginx/nginx.conf.template') -Raw
$config = $template.Replace('__PORT__', [string]$Port).Replace('__PUBLISH_ROOT__', $publishPath)
$configPath = Join-Path $runtimeRoot 'conf/nginx.conf'
$previousConfig = if (Test-Path -LiteralPath $configPath) { [IO.File]::ReadAllText($configPath) } else { $null }
[IO.File]::WriteAllText($configPath, $config, [Text.UTF8Encoding]::new($false))

# Nginx 的成功诊断也写入 stderr，显式检查退出码。
$ErrorActionPreference = 'Continue'
$diagnostics = & $nginxExe -p $prefix -c conf/nginx.conf -t 2>&1
$configExitCode = $LASTEXITCODE
$ErrorActionPreference = 'Stop'
if ($configExitCode -ne 0) {
    if ($null -ne $previousConfig) { [IO.File]::WriteAllText($configPath, $previousConfig, [Text.UTF8Encoding]::new($false)) }
    throw ($diagnostics -join [Environment]::NewLine)
}
if ($Action -eq 'test') {
    Write-Output ($diagnostics -join [Environment]::NewLine)
    return
}

if ($ownedProcess) {
    & $nginxExe -p $prefix -c conf/nginx.conf -s reload
    if ($LASTEXITCODE -ne 0) { throw 'Could not reload project Nginx.' }
} else {
    $probe = [Net.Sockets.TcpClient]::new()
    try {
        $connection = $probe.ConnectAsync('127.0.0.1', $Port)
        if ($connection.Wait(350) -and $probe.Connected) { throw "Port $Port is already in use." }
    } catch {
        if ($_.Exception.Message -eq "Port $Port is already in use.") { throw }
    } finally {
        $probe.Dispose()
    }
    $arguments = @('-p', ('"{0}"' -f $prefix), '-c', 'conf/nginx.conf')
    Start-Process -FilePath $nginxExe -ArgumentList $arguments -WorkingDirectory $runtimeRoot -WindowStyle Hidden -RedirectStandardOutput "$runtimeRoot/logs/launcher.stdout.log" -RedirectStandardError "$runtimeRoot/logs/launcher.stderr.log" | Out-Null
}

$listening = $false
for ($attempt = 0; $attempt -lt 20; $attempt++) {
    $probe = [Net.Sockets.TcpClient]::new()
    try {
        if ($probe.ConnectAsync('127.0.0.1', $Port).Wait(200) -and $probe.Connected) { $listening = $true; break }
    } catch { } finally { $probe.Dispose() }
    Start-Sleep -Milliseconds 100
}
if (-not $listening) { throw "Nginx did not start. Check $runtimeRoot/logs/error.log" }

@{ nginxHome = [IO.Path]::GetFullPath($NginxHome); port = $Port; publishRoot = $publishPath } |
    ConvertTo-Json | Set-Content -LiteralPath $statePath -Encoding utf8
Write-Output "Site base URL: http://127.0.0.1:$Port/"
Write-Output "Publish root: $publishPath"
Write-Output "Runtime config: $configPath"
