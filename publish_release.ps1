param(
    [Parameter(Mandatory=$true)][string]$VersionName,
    [Parameter(Mandatory=$true)][int]$VersionCode,
    [string]$Notes = "기능 개선 및 버그 수정",
    [string]$ApkPath = "",
    [string]$Owner = "Tohosky",
    [string]$Repo = "couple-ledger",
    [string]$AssetName = "couple-ledger-release.apk",
    [bool]$Force = $false
)

$ErrorActionPreference = "Stop"

if ([string]::IsNullOrWhiteSpace($ApkPath)) {
    $ApkPath = Join-Path $PSScriptRoot "우리집_자동가계부.apk"
}

if (-not (Test-Path $ApkPath)) {
    throw "APK not found: $ApkPath"
}

# Read GitHub token strictly in-memory from Git Credential Manager (never printed)
$credInput = "protocol=https`nhost=github.com`n`n"
$credOut = $credInput | git credential fill
$tokenLine = ($credOut -split "`n") | Where-Object { $_ -like "password=*" } | Select-Object -First 1
if (-not $tokenLine) {
    throw "GitHub credential not found in git credential manager."
}
$token = $tokenLine.Substring(9).Trim()
$headers = @{
    "Authorization" = "Bearer $token"
    "Accept" = "application/vnd.github+json"
    "User-Agent" = "CoupleLedger-Publisher"
    "X-GitHub-Api-Version" = "2022-11-28"
}

$tag = "v$($VersionName.TrimStart('v','V'))"
$verClean = $VersionName.TrimStart('v','V')

# 1. Create or fetch existing Release
$release = $null
try {
    $release = Invoke-RestMethod -Uri "https://api.github.com/repos/$Owner/$Repo/releases/tags/$tag" -Headers $headers -Method Get
    Write-Host "Found existing release: $tag (id=$($release.id))"
} catch {
    $relBody = @{
        tag_name = $tag
        name = "우리집 자동 가계부 $tag"
        body = $Notes
        draft = $false
        prerelease = $false
    } | ConvertTo-Json -Depth 5
    $relBytes = [System.Text.Encoding]::UTF8.GetBytes($relBody)
    $release = Invoke-RestMethod -Uri "https://api.github.com/repos/$Owner/$Repo/releases" -Headers $headers -Method Post -ContentType "application/json; charset=utf-8" -Body $relBytes
    Write-Host "Created release: $tag (id=$($release.id))"
}

# 2. Replace asset if already exists, then upload APK
if ($release.assets) {
    foreach ($a in $release.assets) {
        if ($a.name -eq $AssetName) {
            Invoke-RestMethod -Uri "https://api.github.com/repos/$Owner/$Repo/releases/assets/$($a.id)" -Headers $headers -Method Delete | Out-Null
            Write-Host "Deleted old asset: $AssetName"
        }
    }
}

$uploadUrl = "https://uploads.github.com/repos/$Owner/$Repo/releases/$($release.id)/assets?name=$AssetName"
$uploadHeaders = $headers.Clone()
$uploadHeaders["Content-Type"] = "application/vnd.android.package-archive"
$asset = Invoke-RestMethod -Uri $uploadUrl -Headers $uploadHeaders -Method Post -InFile $ApkPath
$apkDownloadUrl = $asset.browser_download_url
Write-Host "Uploaded APK asset: $apkDownloadUrl ($($asset.size) bytes)"

$apkSha256 = (Get-FileHash -Path $ApkPath -Algorithm SHA256).Hash.ToLowerInvariant()
Write-Host "Computed APK SHA-256: $apkSha256"

# 3. Update app-version.json on main branch (for fast rate-limit-free checks)
$verJsonObj = [ordered]@{
    versionCode = $VersionCode
    versionName = $verClean
    apkUrl = $apkDownloadUrl
    sha256 = $apkSha256
    notes = $Notes
    force = $Force
    updatedAt = (Get-Date).ToUniversalTime().ToString("o")
}
$verJsonText = ($verJsonObj | ConvertTo-Json -Depth 5)
$verB64 = [Convert]::ToBase64String([System.Text.Encoding]::UTF8.GetBytes($verJsonText))

$sha = $null
try {
    $existingFile = Invoke-RestMethod -Uri "https://api.github.com/repos/$Owner/$Repo/contents/app-version.json?ref=main" -Headers $headers -Method Get
    $sha = $existingFile.sha
} catch {}

$putBodyObj = @{
    message = "chore: update app-version.json to $tag"
    content = $verB64
    branch = "main"
}
if ($sha) { $putBodyObj["sha"] = $sha }
$putBytes = [System.Text.Encoding]::UTF8.GetBytes(($putBodyObj | ConvertTo-Json -Depth 5))
Invoke-RestMethod -Uri "https://api.github.com/repos/$Owner/$Repo/contents/app-version.json" -Headers $headers -Method Put -ContentType "application/json; charset=utf-8" -Body $putBytes | Out-Null

Write-Host "Published app-version.json for $tag!"
Write-Host "RELEASE_DONE:$tag"
