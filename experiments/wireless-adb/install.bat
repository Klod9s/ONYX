@echo off
setlocal
title ONYX Wireless ADB Probe One-Click Installer
color 0A

echo ==========================================
echo       ONYX WIRELESS ADB PROBE INSTALLER
echo ==========================================
echo.

set "ADB=%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe"
if not exist "%ADB%" (
    echo ERROR: ADB not found at "%ADB%"
    pause
    exit /b 1
)

:: Only search the standalone probe's debug output.
set "APK_DIR=%~dp0build\outputs\apk\debug"
set "APK="
echo Searching for Wireless ADB Probe APK...
for /f "usebackq delims=" %%A in (`powershell -NoProfile -Command "$d=$env:APK_DIR; $m=Join-Path $d 'output-metadata.json'; if (Test-Path -LiteralPath $m) { $j=Get-Content -LiteralPath $m -Raw | ConvertFrom-Json; if ($j.applicationId -eq 'com.onyx.adbprobe' -and @($j.elements).Count -eq 1) { $f=Join-Path $d $j.elements[0].outputFile; if (Test-Path -LiteralPath $f -PathType Leaf) { $f } } }"`) do (
    set "APK=%%A"
)

if not defined APK (
    echo.
    echo ERROR: No valid Wireless ADB Probe debug APK found!
    echo Build it first from the ONYX repository root:
    echo .\gradlew.bat -p experiments/wireless-adb assembleDebug
    pause
    exit /b 1
)

echo.
echo Found APK:
echo "%APK%"
echo.

echo Checking connected devices...
"%ADB%" start-server
if errorlevel 1 (
    echo ERROR: Could not start ADB.
    pause
    exit /b 1
)
"%ADB%" devices

set "DEVICE_COUNT=0"
set "DEVICE_SERIAL="
for /f "skip=1 tokens=1,2" %%A in ('"%ADB%" devices') do (
    if "%%B"=="device" (
        set /a DEVICE_COUNT+=1
        set "DEVICE_SERIAL=%%A"
    )
)

if not "%DEVICE_COUNT%"=="1" (
    echo.
    echo ERROR: Connect exactly one authorized device.
    pause
    exit /b 1
)

echo.
echo Installing Wireless ADB Probe update...
echo.
"%ADB%" -s "%DEVICE_SERIAL%" install -r "%APK%"

if errorlevel 1 (
    echo.
    echo INSTALLATION FAILED!
    pause
    exit /b 1
)

echo.
echo ==========================================
echo       INSTALLATION SUCCESSFUL
echo ==========================================
echo.
echo Wireless ADB Probe updated successfully!
echo Existing app data and pairing identity preserved.
echo Main ONYX app unaffected.
echo.
pause
