@echo off
REM ============================================================================
REM Household Alert - Windows Widget Launcher
REM Builds and runs the optimized Tauri Windows widget
REM ============================================================================

set PROJECT_DIR=%~dp0..\windows-widget
cd /d "%PROJECT_DIR%"

echo.
echo ============================================================================
echo  Household Alert - Windows Widget
echo ============================================================================
echo.

REM Check if Rust is installed
where cargo >nul 2>&1
if %errorlevel% neq 0 (
    echo [ERROR] Rust/Cargo not found. Please install from https://rustup.rs/
    echo.
    pause
    exit /b 1
)

REM Check if Node.js is installed
where node >nul 2>&1
if %errorlevel% neq 0 (
    echo [ERROR] Node.js not found. Please install from https://nodejs.org/
    echo.
    pause
    exit /b 1
)

REM Check if Tauri CLI is available
cargo install --list 2>nul | findstr /i "tauri-cli" >nul
if %errorlevel% neq 0 (
    echo [INFO] Installing Tauri CLI...
    cargo install tauri-cli --version "^2.0"
    if %errorlevel% neq 0 (
        echo [ERROR] Failed to install Tauri CLI
        pause
        exit /b 1
    )
)

REM Install npm dependencies if needed
if not exist "ui\node_modules" (
    echo [INFO] Installing frontend dependencies...
    cd ui
    npm ci 2>nul || npm install
    if %errorlevel% neq 0 (
        echo [ERROR] Failed to install npm dependencies
        cd ..
        pause
        exit /b 1
    )
    cd ..
)

REM Build mode selection
echo.
echo Select build mode:
echo   1. Development (hot reload, debug symbols)
echo   2. Release (optimized, minimal size)
echo   3. Release + Bundle (creates MSI installer)
echo.
set /p MODE="Enter choice [1-3] (default: 1): "
if "%MODE%"=="" set MODE=1

if "%MODE%"=="1" (
    echo.
    echo [INFO] Starting development server with hot reload...
    echo [INFO] Press Ctrl+C to stop
    echo.
    cargo tauri dev
) else if "%MODE%"=="2" (
    echo.
    echo [INFO] Building optimized release binary...
    cargo tauri build --target x86_64-pc-windows-msvc
    if %errorlevel% equ 0 (
        echo.
        echo [SUCCESS] Release build complete!
        echo [INFO] Binary location: target\release\alert-widget.exe
        echo.
        echo Launching...
        start "" "target\release\alert-widget.exe"
    ) else (
        echo [ERROR] Build failed
        pause
        exit /b 1
    )
) else if "%MODE%"=="3" (
    echo.
    echo [INFO] Building release with MSI installer...
    cargo tauri build --target x86_64-pc-windows-msvc --bundles msi
    if %errorlevel% equ 0 (
        echo.
        echo [SUCCESS] Installer created!
        echo [INFO] Check: target\release\bundle\msi\
        echo.
        explorer "target\release\bundle\msi\"
    ) else (
        echo [ERROR] Build failed
        pause
        exit /b 1
    )
) else (
    echo [ERROR] Invalid choice
    pause
    exit /b 1
)

echo.
pause
