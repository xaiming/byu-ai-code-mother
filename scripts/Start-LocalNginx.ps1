[CmdletBinding()]
param(
    [string]$NginxHome,
    [ValidateRange(1024, 65535)]
    [int]$Port = 8081,
    [string]$PublishRoot,
    [ValidateRange(1024, 65535)]
    [int]$PreviewPort = 8082,
    [string]$PreviewRoot,
    [ValidateSet('start', 'stop', 'test')]
    [string]$Action = 'start'
)

$ErrorActionPreference = 'Stop'
$workspaceRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$runtimeRoot = Join-Path $workspaceRoot 'tmp/nginx-local'
$statePath = Join-Path $runtimeRoot 'state.json'
$pidPath = Join-Path $runtimeRoot 'logs/nginx.pid'

if (Test-Path -LiteralPath $statePath) {
    $previousState = Get-Content -LiteralPath $statePath -Raw -Encoding UTF8 | ConvertFrom-Json
    if (-not $NginxHome) { $NginxHome = $previousState.nginxHome }
    if (-not $PSBoundParameters.ContainsKey('Port') -and $previousState.port) { $Port = $previousState.port }
    if (-not $PublishRoot) { $PublishRoot = $previousState.publishRoot }
    if (-not $PSBoundParameters.ContainsKey('PreviewPort') -and $previousState.previewPort) { $PreviewPort = $previousState.previewPort }
    if (-not $PreviewRoot -and $previousState.previewRoot) { $PreviewRoot = $previousState.previewRoot }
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

# Manage only the Nginx process belonging to this project's prefix.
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
if (-not $PreviewRoot) { $PreviewRoot = Join-Path $workspaceRoot 'tmp/code_output' }
if ($Port -eq $PreviewPort) { throw 'Published sites and generated previews must use different ports.' }
$publishPath = [IO.Path]::GetFullPath($PublishRoot).Replace('\', '/')
$previewPath = [IO.Path]::GetFullPath($PreviewRoot).Replace('\', '/')
foreach ($directoryPath in @($publishPath, $previewPath)) {
    if ($directoryPath.Contains('$') -or $directoryPath.Contains('"') -or $directoryPath.Contains([string][char]10) -or $directoryPath.Contains([string][char]13)) {
        throw 'The static resource path contains unsupported Nginx configuration characters.'
    }
}
if ($publishPath.TrimEnd('/') -eq $previewPath.TrimEnd('/') -or
    $publishPath.StartsWith($previewPath.TrimEnd('/') + '/', [StringComparison]::OrdinalIgnoreCase) -or
    $previewPath.StartsWith($publishPath.TrimEnd('/') + '/', [StringComparison]::OrdinalIgnoreCase)) {
    throw 'The published and generated directories must not overlap.'
}
if ($Action -eq 'start') {
    # Check both ports before reload; listeners owned by other programs are not ours.
    $ownedIds = @()
    if ($ownedProcess) {
        $ownedIds += [int]$ownedProcess.ProcessId
        $ownedIds += @(Get-CimInstance Win32_Process -Filter "Name = 'nginx.exe'" |
            Where-Object { $_.ParentProcessId -eq $ownedProcess.ProcessId } | ForEach-Object { [int]$_.ProcessId })
    }
    foreach ($listenPort in @($Port, $PreviewPort)) {
        $foreignListeners = @(Get-NetTCPConnection -LocalPort $listenPort -State Listen -ErrorAction SilentlyContinue |
            Where-Object { $ownedIds -notcontains [int]$_.OwningProcess })
        if ($foreignListeners.Count) { throw "Port $listenPort is already in use by another process." }
    }
}
foreach ($directory in @($publishPath, $previewPath, "$runtimeRoot/conf", "$runtimeRoot/logs", "$runtimeRoot/temp")) {
    New-Item -ItemType Directory -Path $directory -Force | Out-Null
}
Copy-Item -LiteralPath (Join-Path $NginxHome 'conf/mime.types') -Destination "$runtimeRoot/conf/mime.types" -Force
Copy-Item -LiteralPath (Join-Path $workspaceRoot 'deploy/nginx/preview-editor.html') -Destination "$runtimeRoot/conf/preview-editor.html" -Force
# Windows PowerShell 5.1 otherwise reads BOM-less UTF-8 as the system code page.
# Misdecoded multibyte comments can consume a newline and hide the next directive.
$template = Get-Content -LiteralPath (Join-Path $workspaceRoot 'deploy/nginx/nginx.conf.template') -Raw -Encoding UTF8
$config = $template.Replace('__PORT__', [string]$Port).Replace('__PUBLISH_ROOT__', $publishPath).
    Replace('__PREVIEW_PORT__', [string]$PreviewPort).Replace('__PREVIEW_ROOT__', $previewPath)
$configPath = Join-Path $runtimeRoot 'conf/nginx.conf'
$previousConfig = if (Test-Path -LiteralPath $configPath) { [IO.File]::ReadAllText($configPath) } else { $null }
[IO.File]::WriteAllText($configPath, $config, [Text.UTF8Encoding]::new($false))

# Nginx also writes successful diagnostics to stderr; check its exit code explicitly.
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

foreach ($listenPort in @($Port, $PreviewPort)) {
    $listening = $false
    for ($attempt = 0; $attempt -lt 20; $attempt++) {
        $probe = [Net.Sockets.TcpClient]::new()
        try {
            if ($probe.ConnectAsync('127.0.0.1', $listenPort).Wait(200) -and $probe.Connected) { $listening = $true; break }
        } catch { } finally { $probe.Dispose() }
        Start-Sleep -Milliseconds 100
    }
    if (-not $listening) { throw "Nginx did not start on $listenPort. Check $runtimeRoot/logs/error.log" }
}

@{ nginxHome = [IO.Path]::GetFullPath($NginxHome); port = $Port; publishRoot = $publishPath; previewPort = $PreviewPort; previewRoot = $previewPath } |
    ConvertTo-Json | Set-Content -LiteralPath $statePath -Encoding utf8
Write-Output "Site base URL: http://127.0.0.1:$Port/"
Write-Output "Publish root: $publishPath"
Write-Output "Preview base URL: http://127.0.0.1:$PreviewPort/"
Write-Output "Preview root: $previewPath"
Write-Output "Runtime config: $configPath"
