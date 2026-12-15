#!/usr/bin/env pwsh
<#
.SYNOPSIS
    Ding - 1-Command Windows Installer (Downloads Windows Widget + Android APK)
#>

$ErrorActionPreference = "Stop"
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$destDir = Join-Path $env:USERPROFILE "Desktop\Ding"
New-Item -ItemType Directory -Force -Path $destDir | Out-Null

$winUrl = "https://github.com/MRA-CODES/Ding/releases/latest/download/Ding.exe"
$apkUrl = "https://github.com/MRA-CODES/Ding/releases/latest/download/Ding-Android.apk"

$winPath = Join-Path $destDir "Ding.exe"
$apkPath = Join-Path $destDir "Ding-Android.apk"

Write-Host "`n============================================================" -ForegroundColor Cyan
Write-Host "  Ding - Local-LAN Household Sound & Voice Alert Installer" -ForegroundColor Cyan
Write-Host "============================================================`n" -ForegroundColor Cyan

Write-Host "[1/2] Downloading Windows Desktop Widget (Ding.exe)..." -ForegroundColor Green
Invoke-WebRequest -Uri $winUrl -OutFile $winPath -UseBasicParsing

Write-Host "[2/2] Downloading Android App & Widget (Ding-Android.apk)..." -ForegroundColor Green
Invoke-WebRequest -Uri $apkUrl -OutFile $apkPath -UseBasicParsing

Write-Host "`n[DONE] Files saved to: $destDir" -ForegroundColor Green
Write-Host "  - Ding.exe         -> Run on this Windows PC" -ForegroundColor Gray
Write-Host "  - Ding-Android.apk -> Share to your Android phone (Quick Share / USB / Chat)`n" -ForegroundColor Gray

Start-Process "explorer.exe" $destDir
Start-Process $winPath
