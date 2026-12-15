# Ding — Local-LAN Household Sound & Voice Alert

A serverless, database-free, local-LAN peer-to-peer household sound and voice alert app with an Apple Liquid Glass design. Phones and Windows PCs discover each other automatically over your home Wi-Fi and ring instantly—no accounts, no cloud servers, and no subscriptions.

---

## Quick Download (1-Click)

| What you need | Download | Best for |
| --- | --- | --- |
| **Windows Widget + Android APK (Bundle)** | [**Download `Ding-Windows-and-Android.zip`**](https://github.com/MRA-CODES/Ding/releases/latest/download/Ding-Windows-and-Android.zip) | Downloading on your PC, running `Ding.exe`, and sending `Ding-Android.apk` to your phone |
| **Windows Desktop Widget Only** | [**Download `Ding.exe`**](https://github.com/MRA-CODES/Ding/releases/latest/download/Ding.exe) | Windows 10 / 11 PC |
| **Android App + 4×5 Home Widget Only** | [**Download `Ding-Android.apk`**](https://github.com/MRA-CODES/Ding/releases/latest/download/Ding-Android.apk) | Downloading directly on your Android phone |

All builds are also listed on the [**Releases page**](https://github.com/MRA-CODES/Ding/releases/latest).

### 1-Command Windows Download (Both PC Widget + Phone APK)

Open **PowerShell** on Windows and paste this single command to download both `Ding.exe` and `Ding-Android.apk` into `Desktop\Ding`, open the folder, and launch the widget:

```powershell
irm https://raw.githubusercontent.com/MRA-CODES/Ding/main/scripts/install.ps1 | iex
```

---

## Easy Setup Tutorials

### 1. Windows PC Setup (~1 Minute)

1. Download **`Ding.exe`** (from the 1-click bundle above or via the PowerShell command) and move it to a permanent folder (for example `Desktop\Ding\Ding.exe` or `Documents\Ding\Ding.exe`).
2. Double-click **`Ding.exe`**.
   - *If Windows SmartScreen appears:* click **More info** → **Run anyway**.
   - *If Windows Defender Firewall pops up:* allow access on **Private** (and **Public**, if your home Wi-Fi is marked Public).
3. Open **Settings** (gear icon in the top-right of the widget) → **Window & Startup**:
   - Toggle **Launch on Startup** **ON** to auto-start silently when you sign into Windows (no UAC prompts).
   - Click **Allow Now** next to **Windows Firewall** once so Windows stops asking for network permissions on future logins.
   - Toggle **Always on Top** if you want the widget floating over windows instead of pinned to your desktop wallpaper.
4. Customize **Glass Blur**, **Glass Darkness**, **Accent Color**, and **Card Density** live in Settings, or drag the bottom-right corner to resize.

---

### 2. Android Phone Setup (~2 Minutes)

1. Get **`Ding-Android.apk`** onto your phone:
   - **On your phone directly:** tap [**Download `Ding-Android.apk`**](https://github.com/MRA-CODES/Ding/releases/latest/download/Ding-Android.apk) in your phone browser, **or**
   - **From your Windows PC:** share `Ding-Android.apk` from your PC to your phone using Quick Share, Nearby Share, USB, or a messaging app.
2. Tap **`Ding-Android.apk`** on your phone to install it (enable **"Allow from this source"** if Android asks).
3. Open **Ding** and grant **Microphone** (for voice notes) and **Notifications** permissions when prompted.
4. *(Recommended for instant wake-up)* Open **Settings** inside the app and tap **Keep Background Audio Instant** to disable battery optimization so alerts ring even when your screen is locked.
5. **Add the 4×5 Liquid Glass Home Screen Widget:**
   - Long-press an empty area on your Android Home Screen → tap **Widgets** → find **Ding** → drag the **4×5 widget** onto your Home Screen.
   - In the companion app's **Settings → Home Widget Liquid Glass**, adjust **Widget Frost & Specular Glow**, **Widget Glass Opacity**, **Compact Widget Layout**, and **Accent Color** to match your wallpaper.

---

### 3. Pairing Your PC & Phone Over Wi-Fi

1. Make sure both your Windows PC and Android phone are connected to the **same home Wi-Fi network**.
2. On your **first device**, enter a **House Name** (e.g., `Home`), a **4-digit PIN**, and your **Device Name** → tap **Create House**.
3. On your **second device**, wait 1–2 seconds (or tap **Scan / Rescan**) — the discovered household will appear automatically. Enter the **4-digit PIN** and your **Device Name** → tap **Join House**.
4. **You're ready!**
   - Tap **`Ding`** (or **`Test Self`**) to play an instant chime.
   - Press & hold the **Mic** button to send a live voice note.
   - Tap the **`▼`** arrow next to **`Ding`** to send custom presets (`Dinner Ready`, `Come Here`, `Urgent`) or record your own custom alerts in **Manage / Alerts → Custom Alerts**.

---

## Troubleshooting

- **Devices don't see each other on Wi-Fi:**
  - Make sure neither device is on a **Guest Wi-Fi** network with *AP/Client Isolation* enabled, and turn off VPNs on the LAN.
  - On Windows, open **Settings → Window & Startup → Windows Firewall → Allow Now**.
  - On either device, use **Scan LAN** in Settings or Members to re-broadcast presence.
- **Phone doesn't ring while screen is off:**
  - Open **Settings → Background Audio Service → Keep Background Audio Instant** and set battery mode to **Unrestricted**.
  - Check that **Mute / Do Not Disturb** is turned off and **Auto-Play Incoming** is enabled.

---

## Repository Structure & Building from Source

```text
├── windows-widget/       # Windows desktop widget (Tauri 2 + Rust + Vue 3 / TypeScript)
│   ├── src/              # Rust P2P networking (UDP discovery, HTTP/WS, audio, Win32)
│   ├── ui/               # Vue 3 + Pinia Liquid Glass interface
│   ├── capabilities/     # Tauri capability permissions
│   └── icons/            # Application icons
├── android-app/          # Android companion app + 4x5 Glance home-screen widget (Kotlin)
│   ├── app/src/main/     # Jetpack Compose UI, Glance widget, foreground P2P service
│   └── gradle/           # Gradle wrapper
└── scripts/              # Helper installer & build scripts
    ├── install.ps1       # 1-command Windows installer (downloads Ding.exe + Ding-Android.apk)
    ├── run-windows.ps1   # Build/run Windows widget
    ├── run-windows.bat
    ├── build-android-apk.ps1
    └── build-android-apk.bat
```

### Build from Source

- **Windows Widget** (requires Rust, Node.js 18+):
  ```powershell
  npm --prefix windows-widget install
  npm --prefix windows-widget/ui install
  cd windows-widget
  npx tauri build --no-bundle
  ```
- **Android App** (requires JDK 17+, Android SDK API 35):
  ```powershell
  cd android-app
  .\gradlew.bat testDebugUnitTest assembleDebug assembleRelease
  ```
