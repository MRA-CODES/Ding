#!/usr/bin/env pwsh
<#
.SYNOPSIS
    Household Alert - Windows Widget Launcher (PowerShell)
.DESCRIPTION
    Builds and runs the optimized Tauri Windows widget with Mica/Acrylic blur.
#>

param(
    [ValidateSet("dev", "release", "bundle")]
    [string]$Mode = "dev",
    
    [switch]$Clean
)

$RootDir = Split-Path -Parent $PSScriptRoot
$ProjectDir = Join-Path $RootDir "windows-widget"
Set-Location $ProjectDir

Write-Host "`n============================================================================" -ForegroundColor Cyan
Write-Host "  Household Alert - Windows Widget (PowerShell)" -ForegroundColor Cyan
Write-Host "============================================================================`n" -ForegroundColor Cyan

# Check prerequisites
$errors = @()
if (-not (Get-Command cargo -ErrorAction SilentlyContinue)) { $errors += "Rust/Cargo not found. Install from https://rustup.rs/" }
if (-not (Get-Command node -ErrorAction SilentlyContinue)) { $errors += "Node.js not found. Install from https://nodejs.org/" }

if ($errors.Count -gt 0) {
    Write-Host "[ERROR] Missing prerequisites:" -ForegroundColor Red
    $errors | ForEach-Object { Write-Host "  - $_" -ForegroundColor Red }
    exit 1
}

# Install Tauri CLI if needed
if (-not (cargo install --list 2>$null | Select-String "tauri-cli")) {
    Write-Host "[INFO] Installing Tauri CLI..." -ForegroundColor Yellow
    cargo install tauri-cli --version "^2.0" | Out-Null
}

# Clean if requested
if ($Clean) {
    Write-Host "[INFO] Cleaning previous builds..." -ForegroundColor Yellow
    cargo clean
    if (Test-Path "ui\node_modules") { Remove-Item "ui\node_modules" -Recurse -Force }
    if (Test-Path "ui\dist") { Remove-Item "ui\dist" -Recurse -Force }
}

# Install npm deps
if (-not (Test-Path "ui\node_modules")) {
    Write-Host "[INFO] Installing frontend dependencies..." -ForegroundColor Yellow
    Push-Location ui
    npm ci 2>$null -or npm install
    Pop-Location
}

# Execute based on mode
switch ($Mode) {
    "dev" {
        Write-Host "[INFO] Starting development server with hot reload..." -ForegroundColor Green
        Write-Host "[INFO] Press Ctrl+C to stop`n" -ForegroundColor Gray
        cargo tauri dev
    }
    "release" {
        Write-Host "[INFO] Building optimized release binary..." -ForegroundColor Green
        cargo tauri build --target x86_64-pc-windows-msvc
        if ($LASTEXITCODE -eq 0) {
            $exe = "target\release\alert-widget.exe"
            Write-Host "`n[SUCCESS] Release build complete!" -ForegroundColor Green
            Write-Host "[INFO] Binary: $exe" -ForegroundColor Gray
            Write-Host "[INFO] Launching..." -ForegroundColor Yellow
            Start-Process $exe
        } else {
            Write-Host "[ERROR] Build failed" -ForegroundColor Red
            exit 1
        }
    }
    "bundle" {
        Write-Host "[INFO] Building release with MSI installer..." -ForegroundColor Green
        cargo tauri build --target x86_64-pc-windows-msvc --bundles msi
        if ($LASTEXITCODE -eq 0) {
            Write-Host "`n[SUCCESS] Installer created!" -ForegroundColor Green
            Write-Host "[INFO] Check: target\release\bundle\msi\" -ForegroundColor Gray
            Start-Process "explorer.exe" "target\release\bundle\msi\"
        } else {
            Write-Host "[ERROR] Build failed" -ForegroundColor Red
            exit 1
        }
    }
}
