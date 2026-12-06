[CmdletBinding()]
param(
    [switch]$SkipBuild,
    [string]$Serial,
    [switch]$Launch
)

$ErrorActionPreference = 'Stop'
$project = $PSScriptRoot
$repo = (Resolve-Path (Join-Path $project '..\..')).Path
$local = Join-Path $project 'local.properties'
$rootLocal = Join-Path $repo 'local.properties'

if (-not $SkipBuild) {
    if (-not (Test-Path -LiteralPath $local) -and (Test-Path -LiteralPath $rootLocal)) {
        Copy-Item -LiteralPath $rootLocal -Destination $local
    }

    Write-Host 'Building Wireless ADB Probe...'
    & (Join-Path $repo 'gradlew.bat') -p $project assembleDebug
    if ($LASTEXITCODE -ne 0) { throw "Gradle build failed ($LASTEXITCODE). Nothing installed." }
}

$output = Join-Path $project 'build\outputs\apk\debug'
$metadataPath = Join-Path $output 'output-metadata.json'
if (-not (Test-Path -LiteralPath $metadataPath)) {
    throw 'Debug APK metadata missing. Run without -SkipBuild first.'
}
$metadata = Get-Content -LiteralPath $metadataPath -Raw | ConvertFrom-Json
if ($metadata.applicationId -ne 'com.onyx.adbprobe') {
    throw 'Unexpected application ID. Refusing to install.'
}
$elements = @($metadata.elements)
if ($elements.Count -ne 1 -or @($elements[0].filters | Where-Object { $_ }).Count -ne 0) {
    throw 'Expected one universal debug APK. Inspect the APK output directory.'
}
$apk = Join-Path $output $elements[0].outputFile
if (-not (Test-Path -LiteralPath $apk -PathType Leaf)) { throw "APK missing: $apk" }

$adbCommand = Get-Command adb.exe -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
if ($adbCommand) {
    $adb = $adbCommand.Source
} else {
    $sdkPaths = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT)
    foreach ($properties in @($local, $rootLocal)) {
        if (Test-Path -LiteralPath $properties) {
            $line = Get-Content -LiteralPath $properties | Where-Object { $_ -match '^\s*sdk\.dir\s*=' } | Select-Object -First 1
            if ($line) {
                $sdkPaths += (($line -replace '^\s*sdk\.dir\s*=\s*', '').Trim().Replace('\:', ':').Replace('\\', '\'))
            }
        }
    }
    if ($env:LOCALAPPDATA) { $sdkPaths += (Join-Path $env:LOCALAPPDATA 'Android\Sdk') }
    $adb = $null
    foreach ($sdk in $sdkPaths) {
        if (-not $sdk) { continue }
        $candidate = Join-Path $sdk 'platform-tools\adb.exe'
        if (Test-Path -LiteralPath $candidate -PathType Leaf) { $adb = $candidate; break }
    }
    if (-not $adb) { throw 'ADB not found. Add Android SDK platform-tools to PATH.' }
}

$deviceLines = & $adb devices
if ($LASTEXITCODE -ne 0) { throw 'adb devices failed.' }
$ready = @($deviceLines | ForEach-Object {
    if ($_ -match '^(\S+)\s+device\s*$') { $Matches[1] }
})
if ($Serial) {
    if ($ready -notcontains $Serial) { throw "Device $Serial is not connected and authorized." }
} elseif ($ready.Count -eq 1) {
    $Serial = $ready[0]
} else {
    $deviceLines | Write-Host
    throw 'Connect and authorize exactly one device, or use -Serial with a device listed by adb devices.'
}

Write-Host "Installing Wireless ADB Probe on $Serial..."
& $adb -s $Serial install -r $apk
if ($LASTEXITCODE -ne 0) { throw "ADB install failed ($LASTEXITCODE)." }
Write-Host 'Installed successfully. Existing app data was retained.'

if ($Launch) {
    & $adb -s $Serial shell am start -n 'com.onyx.adbprobe/.ProbeActivity'
    if ($LASTEXITCODE -ne 0) { throw 'APK installed, but launching the activity failed.' }
}
