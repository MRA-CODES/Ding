use std::ffi::c_void;
use tauri::WebviewWindow;
use tracing::{debug, warn};

#[cfg(target_os = "windows")]
pub fn apply_rounded_corners(window: &WebviewWindow) -> Result<(), String> {
    use windows::Win32::Foundation::HWND;
    use windows::Win32::Graphics::Dwm::{
        DwmSetWindowAttribute, DWMWA_BORDER_COLOR, DWMWA_COLOR_NONE, DWMWA_WINDOW_CORNER_PREFERENCE,
        DWM_WINDOW_CORNER_PREFERENCE, DWMWCP_ROUND,
    };

    let hwnd = window.hwnd().map_err(|e| e.to_string())?;
    let preference: DWM_WINDOW_CORNER_PREFERENCE = DWMWCP_ROUND; // 2
    let border_none: u32 = DWMWA_COLOR_NONE;

    unsafe {
        DwmSetWindowAttribute(
            HWND(hwnd.0 as _),
            DWMWA_WINDOW_CORNER_PREFERENCE,
            &preference as *const DWM_WINDOW_CORNER_PREFERENCE as *const c_void,
            std::mem::size_of::<DWM_WINDOW_CORNER_PREFERENCE>() as u32,
        )
        .map_err(|e| e.to_string())?;

        // Suppress Windows 11's 1px sharp outer DWM frame border on transparent tool windows
        let _ = DwmSetWindowAttribute(
            HWND(hwnd.0 as _),
            DWMWA_BORDER_COLOR,
            &border_none as *const u32 as *const c_void,
            std::mem::size_of::<u32>() as u32,
        );
    }

    debug!("Applied DWMWCP_ROUND and DWMWA_COLOR_NONE border suppression");
    Ok(())
}

#[cfg(target_os = "windows")]
pub fn configure_desktop_widget_styles(window: &WebviewWindow) -> Result<(), String> {
    use windows::Win32::Foundation::HWND;
    use windows::Win32::UI::WindowsAndMessaging::{
        GetWindowLongPtrW, SetWindowLongPtrW, SetWindowPos, GWL_EXSTYLE, GWL_STYLE,
        HWND_BOTTOM, SWP_FRAMECHANGED, SWP_NOACTIVATE, SWP_NOMOVE, SWP_NOSIZE, WS_EX_APPWINDOW,
        WS_EX_TOOLWINDOW, WS_MAXIMIZEBOX, WS_MINIMIZEBOX,
    };

    let raw_hwnd = window.hwnd().map_err(|e| e.to_string())?;
    let hwnd = HWND(raw_hwnd.0 as _);

    unsafe {
        // Remove maximize/minimize boxes so double-clicking header never maximizes
        let style = GetWindowLongPtrW(hwnd, GWL_STYLE);
        let new_style = style & !(WS_MAXIMIZEBOX.0 as isize) & !(WS_MINIMIZEBOX.0 as isize);
        SetWindowLongPtrW(hwnd, GWL_STYLE, new_style);

        // Add WS_EX_TOOLWINDOW and remove WS_EX_APPWINDOW (hides from Alt+Tab & taskbar)
        let ex_style = GetWindowLongPtrW(hwnd, GWL_EXSTYLE);
        let new_ex_style = (ex_style | (WS_EX_TOOLWINDOW.0 as isize)) & !(WS_EX_APPWINDOW.0 as isize);
        SetWindowLongPtrW(hwnd, GWL_EXSTYLE, new_ex_style);

        // Apply style changes and pin window to bottom Z-order on the desktop
        let _ = SetWindowPos(
            hwnd,
            HWND_BOTTOM,
            0,
            0,
            0,
            0,
            SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE | SWP_FRAMECHANGED,
        );
    }

    debug!("Configured Win32 desktop widget styles (WS_EX_TOOLWINDOW, no maximize, HWND_BOTTOM)");
    Ok(())
}

#[cfg(target_os = "windows")]
pub fn send_to_desktop_bottom(window: &WebviewWindow) {
    use windows::Win32::Foundation::HWND;
    use windows::Win32::UI::WindowsAndMessaging::{
        SetWindowPos, HWND_BOTTOM, SWP_NOACTIVATE, SWP_NOMOVE, SWP_NOSIZE,
    };

    if let Ok(raw_hwnd) = window.hwnd() {
        let hwnd = HWND(raw_hwnd.0 as _);
        unsafe {
            let _ = SetWindowPos(
                hwnd,
                HWND_BOTTOM,
                0,
                0,
                0,
                0,
                SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE,
            );
        }
    }
}

pub fn set_widget_always_on_top(window: &WebviewWindow, always_on_top: bool) {
    let _ = window.set_always_on_top(always_on_top);
    #[cfg(target_os = "windows")]
    if !always_on_top {
        send_to_desktop_bottom(window);
    }
}

#[cfg(not(target_os = "windows"))]
pub fn apply_rounded_corners(_window: &WebviewWindow) -> Result<(), String> {
    Ok(())
}

#[cfg(not(target_os = "windows"))]
pub fn configure_desktop_widget_styles(_window: &WebviewWindow) -> Result<(), String> {
    Ok(())
}

#[cfg(not(target_os = "windows"))]
pub fn send_to_desktop_bottom(_window: &WebviewWindow) {}

#[cfg(target_os = "windows")]
pub fn apply_mica(window: &WebviewWindow) -> Result<(), String> {
    use window_vibrancy::apply_mica;
    apply_mica(window, None).map_err(|e| e.to_string())
}

#[cfg(target_os = "windows")]
pub fn apply_acrylic(window: &WebviewWindow) -> Result<(), String> {
    update_acrylic_tint(window, 20, 0.58)
}

#[cfg(target_os = "windows")]
pub fn update_acrylic_tint(window: &WebviewWindow, _blur_px: u32, _darkness: f32) -> Result<(), String> {
    use window_vibrancy::clear_acrylic;
    // Keep pure per-pixel transparent WebView2 composition so 24px CSS rounded corners
    // render cleanly with zero square DWM acrylic artifacts or white GDI rims.
    let _ = clear_acrylic(window);
    let _ = apply_rounded_corners(window);
    Ok(())
}

#[cfg(not(target_os = "windows"))]
pub fn apply_mica(_window: &WebviewWindow) -> Result<(), String> {
    Ok(())
}

#[cfg(not(target_os = "windows"))]
pub fn apply_acrylic(_window: &WebviewWindow) -> Result<(), String> {
    Ok(())
}

#[cfg(not(target_os = "windows"))]
pub fn update_acrylic_tint(_window: &WebviewWindow, _blur_px: u32, _darkness: f32) -> Result<(), String> {
    Ok(())
}

pub fn setup_window_vibrancy(window: &WebviewWindow) {
    #[cfg(target_os = "windows")]
    {
        if let Err(e) = configure_desktop_widget_styles(window) {
            warn!("Failed to apply desktop widget Win32 styles: {}", e);
        }
        let _ = window_vibrancy::clear_acrylic(window);
        if let Err(e) = apply_rounded_corners(window) {
            warn!("Failed to apply rounded window corners: {}", e);
        }
    }
}
