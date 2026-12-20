param(
    [Parameter(Mandatory)][string]$Apk,
    [switch]$Publish
)
$ErrorActionPreference = 'Stop'
$repo = 'ariful914/SoundEnhance'
$apkPath = (Resolve-Path $Apk).Path
$sdk = $env:ANDROID_HOME
if (!$sdk) {
    $line = Get-Content "$PSScriptRoot/local.properties" | Where-Object { $_ -match '^sdk.dir=' }
    $sdk = $line.Substring(8).Replace('\:', ':').Replace('\\', '\')
}
$tools = Get-ChildItem "$sdk/build-tools/*/apksigner.bat" | Sort-Object FullName | Select-Object -Last 1
$cert = & $tools.FullName verify --print-certs $apkPath
if ($LASTEXITCODE -ne 0 -or !$cert -or ($cert -match 'CN=Android Debug')) {
    throw 'Use a verified APK signed with the distribution key.'
}
$info = & "$($tools.DirectoryName)/aapt.exe" dump badging $apkPath
if ($LASTEXITCODE -ne 0 -or $info[0] -notmatch "^package: name='com\.arif\.soundenhance' versionCode='(\d+)' versionName='([^']+)'") {
    throw 'Invalid PureWave APK'
}
$code = [long]$Matches[1]
$name = $Matches[2]
$dir = Join-Path $PSScriptRoot "build/github/build-$code"
New-Item -ItemType Directory -Force -Path $dir | Out-Null
Copy-Item $apkPath "$dir/PureWave.apk" -Force
$json = [ordered]@{
    versionCode = $code
    versionName = $name
    sha256 = (Get-FileHash "$dir/PureWave.apk" -Algorithm SHA256).Hash
} | ConvertTo-Json
[IO.File]::WriteAllText("$dir/version.json", $json)
Write-Output "Prepared $dir"
if ($Publish) {
    $gh = (Get-Command gh.exe -CommandType Application -ErrorAction SilentlyContinue).Source
    if (!$gh) {
        $gh = Join-Path $env:ProgramFiles 'GitHub CLI\gh.exe'
        if (!(Test-Path -LiteralPath $gh -PathType Leaf)) {
            throw 'GitHub CLI not found. Install it with winget install --id GitHub.cli'
        }
    }
    & $gh release create "build-$code" "$dir/PureWave.apk" "$dir/version.json" --repo $repo --title "PureWave $name" --generate-notes --latest
    if ($LASTEXITCODE -ne 0) { throw 'GitHub release failed' }
}
