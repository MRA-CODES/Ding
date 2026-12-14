# Ding — Local-LAN Household Sound & Voice Alert

A serverless, database-free, local-LAN peer-to-peer household sound and voice alert system built with an Apple Liquid Glass aesthetic. Phones and Windows PCs discover each other over Wi-Fi and communicate directly without cloud servers or accounts.

## Repository Structure

```text
├── windows-widget/       # Windows 11 desktop widget (Tauri 2 + Rust + Vue 3 / TypeScript)
│   ├── src/              # Rust P2P networking (UDP discovery, HTTP/WebSocket, audio, Win32)
│   ├── ui/               # Vue 3 + Pinia Liquid Glass widget interface
│   ├── capabilities/     # Tauri capability permissions
│   └── icons/            # Application icons
├── android-app/          # Android companion app + 4x5 Glance home-screen widget (Kotlin)
│   ├── app/src/main/     # Jetpack Compose UI, Glance widget, foreground P2P service
│   └── gradle/           # Gradle wrapper
└── scripts/              # Build & launch helper scripts for Windows and Android
    ├── run-windows.ps1
    ├── run-windows.bat
    ├── build-android-apk.ps1
    └── build-android-apk.bat
```

## Features

- **Zero-Cloud Local LAN P2P:** Automatic UDP broadcast discovery (`42424`) and direct peer HTTP/WebSocket messaging (`8080` / `8081`).
- **4-Digit PIN Household Pairing:** Salted PBKDF2-HMAC-SHA256 verification and household handshake.
- **1-Tap Sound & Voice Notes:** Send a default chime, custom recorded sound presets, or press-and-hold voice notes to any household device or test locally.
- **Desktop & Home-Screen Widgets:**
  - **Windows 11 (`windows-widget/`):** Frameless desktop-pinned Liquid Glass widget with live Blur, Darkness, Accent Color, Card Density, Float-on-Top, Mute/DND, Auto-Play, and corner resize.
  - **Android (`android-app/`):** Jetpack Compose companion app and 4x5 Jetpack Glance home-screen widget with floating voice overlay and background listener service.

## Prerequisites

- **Windows Widget:** [Rust](https://rustup.rs/) (stable), [Node.js](https://nodejs.org/) 18+, WebView2 (built into Windows 11)
- **Android App:** JDK 17+, Android SDK (API 35)

## Quick Start

### Windows Desktop Widget

```powershell
# Install UI & Tauri CLI dependencies
npm --prefix windows-widget install
npm --prefix windows-widget/ui install

# Run in development mode
cd windows-widget
npx tauri dev
```

Or use the helper script from the repository root:

```powershell
.\scripts\run-windows.ps1 -Mode dev
```

### Android App & 4x5 Glance Widget

```powershell
cd android-app
.\gradlew.bat testDebugUnitTest assembleDebug
# Release APK (R8 minified)
.\gradlew.bat assembleRelease
```

Or use the helper script from the repository root:

```powershell
.\scripts\build-android-apk.ps1 -BuildType release
```
