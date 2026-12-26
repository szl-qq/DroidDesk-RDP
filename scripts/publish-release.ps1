# 一键发布 DroidDesk RDP 到 GitHub（清理旧文件 → 提交 → 推送 main → 打 tag → 创建 Release 并上传 APK）
# 用法：在仓库根目录运行  powershell -ExecutionPolicy Bypass -File scripts\publish-release.ps1
#       发布指定版本：      powershell -ExecutionPolicy Bypass -File scripts\publish-release.ps1 -Version 2.2.0
# 令牌从 %USERPROFILE%\.git-credentials 读取，不会打印到屏幕。
param([string]$Version = "2.2.0")
$ErrorActionPreference = "Stop"
$Tag = "v$Version"
$RepoName = "DroidDesk-RDP"
$RepoRoot = Split-Path -Parent $PSScriptRoot
Set-Location $RepoRoot

if (-not (Test-Path ".git")) { throw "未找到 .git，请确认脚本位于仓库的 scripts 目录内" }

# 0) 清理历史版本已移除的旧文件（设置页改为底部导航 Fragment；旧版一次性发布脚本）
foreach ($old in @(
    "android\app\src\main\java\com\droiddesk\app\ui\SettingsActivity.kt",
    "android\app\src\main\res\layout\activity_settings.xml",
    "scripts\publish-v2.0.2.ps1",
    "scripts\publish-v2.1.0.ps1"
)) {
    if (Test-Path $old) { Remove-Item -Force $old; Write-Host "已移除旧文件：$old" }
}

# 1) 读取 GitHub 令牌
$credFile = Join-Path $env:USERPROFILE ".git-credentials"
if (-not (Test-Path $credFile)) { throw "未找到 $credFile，请先成功 git push 一次或配置凭据" }
$credLine = Get-Content $credFile | Where-Object { $_ -match "github\.com" } | Select-Object -First 1
if (-not $credLine) { throw ".git-credentials 中没有 github.com 凭据" }
$m = [regex]::Match($credLine, "https://([^:]+):([^@]+)@github\.com")
if (-not $m.Success) { throw "无法解析 .git-credentials 中的 github.com 凭据" }
$GhUser = $m.Groups[1].Value
$Token = [System.Uri]::UnescapeDataString($m.Groups[2].Value)

# 2) 提交、推送 main、打标签
git add -A
$pending = git status --porcelain
if ($pending) {
    git commit -m "release: v$Version"
    if ($LASTEXITCODE -ne 0) { throw "git commit 失败" }
} else {
    Write-Host "工作区无新改动，跳过提交"
}
git push origin main
if ($LASTEXITCODE -ne 0) { throw "git push origin main 失败" }
if (-not (git tag --list $Tag)) { git tag -a $Tag -m "DroidDesk RDP v$Version" }
git push origin $Tag
if ($LASTEXITCODE -ne 0) { throw "git push origin $Tag 失败" }

# 3) 创建 GitHub Release（已存在则复用）并上传 APK
$Headers = @{
    Authorization = "Bearer $Token"
    Accept = "application/vnd.github+json"
    "User-Agent" = "DroidDesk-RDP-Publisher"
}
$Api = "https://api.github.com/repos/$GhUser/$RepoName"
$release = $null
try { $release = Invoke-RestMethod -Uri "$Api/releases/tags/$Tag" -Headers $Headers } catch { }
if (-not $release) {
    $notesPath = Join-Path $RepoRoot "release\RELEASE_NOTES-v$Version.md"
    $notes = Get-Content -Raw -Encoding UTF8 $notesPath
    $payload = @{ tag_name = $Tag; name = "DroidDesk RDP v$Version"; body = $notes; draft = $false; prerelease = $false } | ConvertTo-Json -Depth 4
    $bytes = [System.Text.Encoding]::UTF8.GetBytes($payload)
    $release = Invoke-RestMethod -Method Post -Uri "$Api/releases" -Headers $Headers -ContentType "application/json; charset=utf-8" -Body $bytes
    if (-not $release) { throw "创建 Release 失败" }
}
$apkPath = Join-Path $RepoRoot "release\DroidDesk-RDP-v$Version.apk"
if (-not (Test-Path $apkPath)) { throw "未找到 $apkPath" }
$uploadUrl = ($release.upload_url -replace "\{\?name,label\}", "") + "?name=DroidDesk-RDP-v$Version.apk"
$uploadHeaders = $Headers.Clone()
$uploadHeaders["Content-Type"] = "application/vnd.android.package-archive"
$apkBytes = [System.IO.File]::ReadAllBytes($apkPath)
Invoke-RestMethod -Method Post -Uri $uploadUrl -Headers $uploadHeaders -Body $apkBytes | Out-Null
Write-Host "发布完成：$($release.html_url)"
