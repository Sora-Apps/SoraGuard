<#
.SYNOPSIS
    Generates update.json and a .sha256 checksum file for a SoraGuard release APK.
.EXAMPLE
    .\scripts\create-update-manifest.ps1 `
        -ApkPath ".\SoraGuard-v1.0.0.apk" `
        -VersionCode 1 `
        -VersionName "1.0.0" `
        -ApkUrl "https://github.com/Sora-Apps/SoraGuard/releases/download/v1.0.0/SoraGuard-v1.0.0.apk" `
        -Changelog "- Initial SoraGuard release with in-app updater & SHA-256 verification"
#>
param(
    [Parameter(Mandatory = $true)]
    [string]$ApkPath,

    [Parameter(Mandatory = $true)]
    [int]$VersionCode,

    [Parameter(Mandatory = $true)]
    [string]$VersionName,

    [Parameter(Mandatory = $true)]
    [string]$ApkUrl,

    [string]$Changelog = "",
    [string]$ChangelogDe = "",
    [string]$ChangelogEn = "",
    [string]$OutputDir = "."
)

$ErrorActionPreference = "Stop"

if (-not (Test-Path $ApkPath)) {
    throw "APK not found: $ApkPath"
}
if (-not $ApkUrl.StartsWith("https://", [System.StringComparison]::OrdinalIgnoreCase)) {
    throw "ApkUrl must start with https:// for security reasons."
}

$apkItem = Get-Item $ApkPath
$sha256 = (Get-FileHash -Path $apkItem.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
$todayIso = (Get-Date).ToString("yyyy-MM-dd")

$manifest = [ordered]@{
    versionCode = $VersionCode
    versionName = $VersionName
    apkUrl      = $ApkUrl
    sha256      = $sha256
    sizeBytes   = $apkItem.Length
    publishedAt = $todayIso
    changelog   = $Changelog
}
if (-not [string]::IsNullOrWhiteSpace($ChangelogDe)) {
    $manifest["changelogDe"] = $ChangelogDe
}
if (-not [string]::IsNullOrWhiteSpace($ChangelogEn)) {
    $manifest["changelogEn"] = $ChangelogEn
}

if (-not (Test-Path $OutputDir)) {
    New-Item -ItemType Directory -Path $OutputDir -Force | Out-Null
}

$jsonPath = Join-Path $OutputDir "update.json"
$shaPath = Join-Path $OutputDir "$($apkItem.Name).sha256"

($manifest | ConvertTo-Json -Depth 4) | Set-Content -Path $jsonPath -Encoding UTF8
"$sha256  $($apkItem.Name)" | Set-Content -Path $shaPath -Encoding ASCII

Write-Host "Created:" -ForegroundColor Green
Write-Host "  Manifest : $jsonPath"
Write-Host "  SHA-256  : $shaPath ($sha256)"
Write-Host "  Size     : $([math]::Round($apkItem.Length / 1MB, 2)) MB"
