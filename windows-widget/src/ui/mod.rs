pub mod commands;

use tauri::{AppHandle, Manager};

pub fn setup_window(app: &AppHandle) {
    if let Some(window) = app.get_webview_window("main") {
        // Window is already configured via tauri.conf.json
        // Additional runtime setup can go here
    }
}
