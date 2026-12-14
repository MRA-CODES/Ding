@echo off
REM ============================================================================
REM Household Alert - Android APK Builder
REM Builds the Android app and installs via ADB if device connected
REM ============================================================================

set PROJECT_DIR=%~dp0..\android-app
cd /d "%PROJECT_DIR%"

echo.
echo ============================================================================
echo  Household Alert - Android APK Builder
echo ============================================================================
echo.

REM Check if Java is available
where java >nul 2>&1
if %errorlevel% neq 0 (
    echo [ERROR] Java not found. Please install JDK 17+ and add to PATH
    echo.
    pause
    exit /b 1
)

REM Check if gradlew exists
if not exist "gradlew.bat" (
    echo [ERROR] gradlew.bat not found in android-app\
    echo [INFO] Run this from the project root directory
    pause
    exit /b 1
)

REM Make gradlew executable (for Git Bash/WSL compatibility)
if exist "gradlew" (
    chmod +x gradlew 2>nul
)

REM Check ADB availability
where adb >nul 2>&1
set HAS_ADB=0
if %errorlevel% equ 0 set HAS_ADB=1

REM Build type selection
echo Select build type:
echo   1. Debug (fast, debuggable, larger)
echo   2. Release (optimized, signed, minimal size ~<20MB)
echo.
set /p BUILD_TYPE="Enter choice [1-2] (default: 1): "
if "%BUILD_TYPE%"=="" set BUILD_TYPE=1

if "%BUILD_TYPE%"=="1" (
    set GRADLE_TASK=assembleDebug
    set APK_PATH=app\build\outputs\apk\debug\app-debug.apk
    echo.
    echo [INFO] Building Debug APK...
) else if "%BUILD_TYPE%"=="2" (
    set GRADLE_TASK=assembleRelease
    set APK_PATH=app\build\outputs\apk\release\app-release.apk
    echo.
    echo [INFO] Building Release APK (optimized, R8, split APKs)... 
) else (
    echo [ERROR] Invalid choice
    pause
    exit /b 1
)

REM Run Gradle build
echo.
echo [INFO] Running: gradlew %GRADLE_TASK%
call gradlew.bat %GRADLE_TASK% --no-daemon --parallel --configure-on-demand
if %errorlevel% neq 0 (
    echo.
    echo [ERROR] Build failed
    pause
    exit /b 1
)

echo.
echo [SUCCESS] Build complete!
echo [INFO] APK: %APK_PATH%

REM Check APK size
if exist "%APK_PATH%" (
    for %%f in ("%APK_PATH%") do set APK_SIZE=%%~zf
    set /a APK_SIZE_MB=%APK_SIZE% / 1024 / 1024
    echo [INFO] APK Size: %APK_SIZE_MB% MB
    if %APK_SIZE_MB% gtr 20 (
        echo [WARNING] APK exceeds 20 MB target. Consider enabling more R8 optimizations.
    )
)

REM ADB Install
if %HAS_ADB% equ 1 (
    echo.
    echo Checking for connected devices...
    adb devices | findstr /r /c:"device$" >nul
    if %errorlevel% equ 0 (
        echo [INFO] Device found. Installing...
        adb install -r "%APK_PATH%"
        if %errorlevel% equ 0 (
            echo.
            echo [SUCCESS] App installed on device!
            echo.
            echo Launching app...
            adb shell monkey -p com.household.alert -c android.intent.category.LAUNCHER 1 >nul 2>&1
        ) else (
            echo [ERROR] Install failed. Try: adb uninstall com.household.alert first
        )
    ) else (
        echo [INFO] No device connected via ADB. Skipping install.
        echo [INFO] To install manually: adb install -r "%APK_PATH%"
    )
) else (
    echo.
    echo [INFO] ADB not in PATH. Skipping device install.
    echo [INFO] To install manually: adb install -r "%APK_PATH%"
)

echo.
echo ============================================================================
echo  Build Complete
echo ============================================================================
echo.
pause
