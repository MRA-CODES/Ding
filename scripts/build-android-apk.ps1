#!/usr/bin/env pwsh
<#
.SYNOPSIS
    Household Alert - Android APK Builder (PowerShell)
.DESCRIPTION
    Builds the Android app and installs via ADB if device connected.
#>

param(
    [ValidateSet("debug", "release")]
    [string]$BuildType = "debug",
    
    [switch]$Clean,
    
    [switch]$NoInstall
)

$RootDir = Split-Path -Parent $PSScriptRoot
$ProjectDir = Join-Path $RootDir "android-app"
Set-Location $ProjectDir

Write-Host "`n============================================================================" -ForegroundColor Cyan
Write-Host "  Household Alert - Android APK Builder (PowerShell)" -ForegroundColor Cyan
Write-Host "============================================================================`n" -ForegroundColor Cyan

# Check prerequisites
$errors = @()
if (-not (Get-Command java -ErrorAction SilentlyContinue)) { $errors += "Java/JDK not found. Install JDK 17+" }
if (-not (Test-Path "gradlew.bat")) { $errors += "gradlew.bat not found in android-app\" }

if ($errors.Count -gt 0) {
    Write-Host "[ERROR] Missing prerequisites:" -ForegroundColor Red
    $errors | ForEach-Object { Write-Host "  - $_" -ForegroundColor Red }
    exit 1
}

$hasAdb = $null -ne (Get-Command adb -ErrorAction SilentlyContinue)

# Clean if requested
if ($Clean) {
    Write-Host "[INFO] Cleaning previous builds..." -ForegroundColor Yellow
    .\gradlew.bat clean --no-daemon | Out-Null
}

# Determine gradle task and APK path
$task = if ($BuildType -eq "debug") { "assembleDebug" } else { "assembleRelease" }
$apkRelPath = if ($BuildType -eq "debug") { "app\build\outputs\apk\debug\app-debug.apk" } else { "app\build\outputs\apk\release\app-release.apk" }
$apkPath = Join-Path $ProjectDir $apkRelPath

Write-Host "[INFO] Building $BuildType APK..." -ForegroundColor Green
Write-Host "[INFO] Running: gradlew $task`n" -ForegroundColor Gray

# Run Gradle build
.\gradlew.bat $task --no-daemon --parallel --configure-on-demand
if ($LASTEXITCODE -ne 0) {
    Write-Host "`n[ERROR] Build failed" -ForegroundColor Red
    exit 1
}

Write-Host "`n[SUCCESS] Build complete!" -ForegroundColor Green
Write-Host "[INFO] APK: $apkPath" -ForegroundColor Gray

# Check APK size
if (Test-Path $apkPath) {
    $sizeMB = [math]::Round((Get-Item $apkPath).Length / 1MB, 1)
    Write-Host "[INFO] APK Size: $sizeMB MB" -ForegroundColor Gray
    if ($sizeMB -gt 20) {
        Write-Host "[WARNING] APK exceeds 20 MB target. Consider more R8 optimizations." -ForegroundColor Yellow
    }
}

# ADB Install
if ($hasAdb -and -not $NoInstall) {
    Write-Host "`n[INFO] Checking for connected devices..." -ForegroundColor Yellow
    $devices = adb devices 2>$null | Where-Object { $_ -match "device$" }
    
    if ($devices) {
        Write-Host "[INFO] Device found. Installing..." -ForegroundColor Green
        $result = adb install -r $apkPath 2>&1
        if ($LASTEXITCODE -eq 0) {
            Write-Host "[SUCCESS] App installed on device!" -ForegroundColor Green
            Write-Host "[INFO] Launching app..." -ForegroundColor Yellow
            adb shell monkey -p com.household.alert -c android.intent.category.LAUNCHER 1 >$null 2>&1
        } else {
            Write-Host "[ERROR] Install failed:" -ForegroundColor Red
            Write-Host $result -ForegroundColor Red
            Write-Host "[HINT] Try: adb uninstall com.household.alert" -ForegroundColor Yellow
        }
    } else {
        Write-Host "[INFO] No device connected via ADB. Skipping install." -ForegroundColor Yellow
        Write-Host "[INFO] To install manually: adb install -r `"$apkPath`"" -ForegroundColor Gray
    }
} elseif (-not $hasAdb) {
    Write-Host "`n[INFO] ADB not in PATH. Skipping device install." -ForegroundColor Yellow
    Write-Host "[INFO] To install manually: adb install -r `"$apkPath`"" -ForegroundColor Gray
} else {
    Write-Host "`n[INFO] Skipping device install (--NoInstall specified)." -ForegroundColor Gray
}

Write-Host "`n============================================================================" -ForegroundColor Cyan
Write-Host "  Build Complete" -ForegroundColor Cyan
Write-Host "============================================================================`n" -ForegroundColor Cyan
