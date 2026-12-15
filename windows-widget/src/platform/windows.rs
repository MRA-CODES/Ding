use std::ffi::c_void;
use tauri::WebviewWindow;
use tracing::{debug, warn};

#[cfg(target_os = "windows")]
pub fn apply_rounded_corners(window: &WebviewWindow) -> Result<(), String> {
    use windows::Win32::Foundation::HWND;
    use windows::Win32::Graphics::Dwm::{
        DwmSetWindowAttribute, DWMWA_BORDER_COLOR, DWMWA_COLOR_NONE,
        DWMWA_WINDOW_CORNER_PREFERENCE, DWM_WINDOW_CORNER_PREFERENCE, DWMWCP_ROUND,
    };

    let hwnd = window.hwnd().map_err(|e| e.to_string())?;
    let preference: DWM_WINDOW_CORNER_PREFERENCE = DWMWCP_ROUND; // 2
    let border_none: u32 = DWMWA_COLOR_NONE;

    let _ = window.set_shadow(false);

    unsafe {
        DwmSetWindowAttribute(
            HWND(hwnd.0 as _),
            DWMWA_WINDOW_CORNER_PREFERENCE,
            &preference as *const DWM_WINDOW_CORNER_PREFERENCE as *const c_void,
            std::mem::size_of::<DWM_WINDOW_CORNER_PREFERENCE>() as u32,
        )
        .map_err(|e| e.to_string())?;

        // Suppress Windows 11's 1px outer DWM frame border without disabling DWM composition
        let _ = DwmSetWindowAttribute(
            HWND(hwnd.0 as _),
            DWMWA_BORDER_COLOR,
            &border_none as *const u32 as *const c_void,
            std::mem::size_of::<u32>() as u32,
        );
    }

    debug!("Applied DWMWCP_ROUND and DWMWA_COLOR_NONE");
    Ok(())
}

#[cfg(target_os = "windows")]
static ORIG_WNDPROC: std::sync::atomic::AtomicIsize = std::sync::atomic::AtomicIsize::new(0);

#[cfg(target_os = "windows")]
unsafe extern "system" fn widget_wnd_proc(
    hwnd: windows::Win32::Foundation::HWND,
    msg: u32,
    wparam: windows::Win32::Foundation::WPARAM,
    lparam: windows::Win32::Foundation::LPARAM,
) -> windows::Win32::Foundation::LRESULT {
    use windows::Win32::Foundation::{LPARAM, LRESULT};
    use windows::Win32::UI::WindowsAndMessaging::{
        CallWindowProcW, DefWindowProcW, WNDPROC, WM_NCACTIVATE, WM_NCCALCSIZE,
        WM_NCLBUTTONDBLCLK, WM_NCPAINT,
    };
    const WM_SYNCPAINT: u32 = 0x0088;
    const HTCAPTION: usize = 2;

    match msg {
        // Zero non-client insets: entire window rect is client area
        WM_NCCALCSIZE => return LRESULT(0),
        // Never allow Windows/uxtheme to paint a non-client caption or thick frame border
        WM_NCPAINT | WM_SYNCPAINT => return LRESULT(0),
        // Pass lParam = -1 so DefWindowProcW updates activation without repainting non-client chrome
        WM_NCACTIVATE => {
            let orig = ORIG_WNDPROC.load(std::sync::atomic::Ordering::Acquire);
            if orig != 0 {
                let proc_fn: WNDPROC = std::mem::transmute(orig);
                return CallWindowProcW(proc_fn, hwnd, msg, wparam, LPARAM(-1));
            }
            return DefWindowProcW(hwnd, msg, wparam, LPARAM(-1));
        }
        // Ignore double-click on header drag region so widget never attempts to maximize
        WM_NCLBUTTONDBLCLK if wparam.0 == HTCAPTION => return LRESULT(0),
        _ => {}
    }

    let orig = ORIG_WNDPROC.load(std::sync::atomic::Ordering::Acquire);
    if orig != 0 {
        let proc_fn: WNDPROC = std::mem::transmute(orig);
        CallWindowProcW(proc_fn, hwnd, msg, wparam, lparam)
    } else {
        DefWindowProcW(hwnd, msg, wparam, lparam)
    }
}

#[cfg(target_os = "windows")]
unsafe fn apply_clean_window_styles(hwnd: windows::Win32::Foundation::HWND, to_bottom: bool) {
    use windows::Win32::UI::WindowsAndMessaging::{
        GetWindowLongPtrW, SetWindowLongPtrW, SetWindowPos, GWL_EXSTYLE, GWL_STYLE,
        GWLP_WNDPROC, HWND_BOTTOM, SWP_FRAMECHANGED, SWP_NOACTIVATE, SWP_NOMOVE, SWP_NOSIZE,
        SWP_NOZORDER, WS_BORDER, WS_CAPTION, WS_DLGFRAME, WS_EX_APPWINDOW, WS_EX_CLIENTEDGE,
        WS_EX_DLGMODALFRAME, WS_EX_TOOLWINDOW, WS_EX_WINDOWEDGE, WS_MAXIMIZEBOX, WS_MINIMIZEBOX,
        WS_SYSMENU,
    };

    // Install non-client suppression subclass once so Windows never draws a titlebar or border
    let current_proc = GetWindowLongPtrW(hwnd, GWLP_WNDPROC);
    let hook_addr = widget_wnd_proc as *const () as isize;
    if current_proc != hook_addr && ORIG_WNDPROC.load(std::sync::atomic::Ordering::Acquire) == 0 {
        let prev = SetWindowLongPtrW(hwnd, GWLP_WNDPROC, hook_addr);
        if prev != 0 && prev != hook_addr {
            ORIG_WNDPROC.store(prev, std::sync::atomic::Ordering::Release);
        }
    }

    // Strip caption/border/dlgframe/sysmenu/min/max boxes while keeping WS_THICKFRAME for drag resize
    let style = GetWindowLongPtrW(hwnd, GWL_STYLE);
    let new_style = style
        & !(WS_MAXIMIZEBOX.0 as isize)
        & !(WS_MINIMIZEBOX.0 as isize)
        & !(WS_CAPTION.0 as isize)
        & !(WS_SYSMENU.0 as isize)
        & !(WS_BORDER.0 as isize)
        & !(WS_DLGFRAME.0 as isize);
    SetWindowLongPtrW(hwnd, GWL_STYLE, new_style);

    // Add WS_EX_TOOLWINDOW and strip window/client edges & WS_EX_APPWINDOW
    let ex_style = GetWindowLongPtrW(hwnd, GWL_EXSTYLE);
    let new_ex_style = (ex_style | (WS_EX_TOOLWINDOW.0 as isize))
        & !(WS_EX_APPWINDOW.0 as isize)
        & !(WS_EX_WINDOWEDGE.0 as isize)
        & !(WS_EX_CLIENTEDGE.0 as isize)
        & !(WS_EX_DLGMODALFRAME.0 as isize);
    SetWindowLongPtrW(hwnd, GWL_EXSTYLE, new_ex_style);

    let (insert_after, flags) = if to_bottom {
        (HWND_BOTTOM, SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE | SWP_FRAMECHANGED)
    } else {
        (
            HWND_BOTTOM,
            SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE | SWP_NOZORDER | SWP_FRAMECHANGED,
        )
    };
    let _ = SetWindowPos(hwnd, insert_after, 0, 0, 0, 0, flags);
}

#[cfg(target_os = "windows")]
pub fn configure_desktop_widget_styles(window: &WebviewWindow) -> Result<(), String> {
    use windows::Win32::Foundation::HWND;

    let raw_hwnd = window.hwnd().map_err(|e| e.to_string())?;
    let hwnd = HWND(raw_hwnd.0 as _);
    unsafe {
        apply_clean_window_styles(hwnd, true);
    }

    debug!("Configured Win32 desktop widget styles & WndProc non-client suppression");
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
    {
        use windows::Win32::Foundation::HWND;
        use windows::Win32::UI::WindowsAndMessaging::{
            SetWindowPos, HWND_BOTTOM, HWND_NOTOPMOST, HWND_TOPMOST, SWP_NOACTIVATE, SWP_NOMOVE,
            SWP_NOSIZE,
        };
        if let Ok(raw_hwnd) = window.hwnd() {
            let hwnd = HWND(raw_hwnd.0 as _);
            unsafe {
                if always_on_top {
                    let _ = SetWindowPos(
                        hwnd,
                        HWND_TOPMOST,
                        0,
                        0,
                        0,
                        0,
                        SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE,
                    );
                } else {
                    let _ = SetWindowPos(
                        hwnd,
                        HWND_NOTOPMOST,
                        0,
                        0,
                        0,
                        0,
                        SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE,
                    );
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
                // Re-apply clean styles in case tao's set_always_on_top diff reset GWL_STYLE/GWL_EXSTYLE
                apply_clean_window_styles(hwnd, !always_on_top);
            }
        }
    }
}

#[cfg(target_os = "windows")]
const STARTUP_REG_KEY: &str = r"HKCU\Software\Microsoft\Windows\CurrentVersion\Run";
#[cfg(target_os = "windows")]
const STARTUP_VALUE_NAME: &str = "DingAlertWidget";
#[cfg(target_os = "windows")]
const FIREWALL_RULE_NAME: &str = "Ding Household Alert";
#[cfg(target_os = "windows")]
const CREATE_NO_WINDOW: u32 = 0x08000000;

#[cfg(target_os = "windows")]
pub fn is_launch_on_startup_enabled() -> bool {
    use std::os::windows::process::CommandExt;
    use std::process::Command;

    Command::new("reg")
        .args(["query", STARTUP_REG_KEY, "/v", STARTUP_VALUE_NAME])
        .creation_flags(CREATE_NO_WINDOW)
        .output()
        .map(|o| o.status.success())
        .unwrap_or(false)
}

#[cfg(target_os = "windows")]
pub fn set_launch_on_startup(enabled: bool) -> Result<(), String> {
    use std::os::windows::process::CommandExt;
    use std::process::Command;

    if enabled {
        let exe = std::env::current_exe().map_err(|e| e.to_string())?;
        let quoted = format!("\"{}\"", exe.to_string_lossy());
        let out = Command::new("reg")
            .args([
                "add",
                STARTUP_REG_KEY,
                "/v",
                STARTUP_VALUE_NAME,
                "/t",
                "REG_SZ",
                "/d",
                &quoted,
                "/f",
            ])
            .creation_flags(CREATE_NO_WINDOW)
            .output()
            .map_err(|e| e.to_string())?;
        if !out.status.success() {
            return Err(String::from_utf8_lossy(&out.stderr).trim().to_string());
        }
    } else {
        let _ = Command::new("reg")
            .args(["delete", STARTUP_REG_KEY, "/v", STARTUP_VALUE_NAME, "/f"])
            .creation_flags(CREATE_NO_WINDOW)
            .output();
    }
    Ok(())
}

#[cfg(target_os = "windows")]
pub fn is_firewall_rule_configured() -> bool {
    use std::os::windows::process::CommandExt;
    use std::process::Command;

    let Ok(exe) = std::env::current_exe() else {
        return false;
    };
    let exe_lower = exe.to_string_lossy().to_lowercase();
    let Ok(out) = Command::new("netsh")
        .args([
            "advfirewall",
            "firewall",
            "show",
            "rule",
            &format!("name={}", FIREWALL_RULE_NAME),
            "verbose",
        ])
        .creation_flags(CREATE_NO_WINDOW)
        .output()
    else {
        return false;
    };
    if !out.status.success() {
        return false;
    }
    let text = String::from_utf8_lossy(&out.stdout).to_lowercase();
    text.contains(&exe_lower) && text.contains("allow")
}

#[cfg(target_os = "windows")]
pub fn allow_windows_firewall() -> Result<bool, String> {
    use std::os::windows::process::CommandExt;
    use std::process::Command;

    let exe = std::env::current_exe().map_err(|e| e.to_string())?;
    let exe_str = exe.to_string_lossy().replace('\'', "''");
    let rule = FIREWALL_RULE_NAME;

    let inner = format!(
        "netsh advfirewall firewall delete rule name='{rule}' | Out-Null; \
         netsh advfirewall firewall add rule name='{rule}' dir=in action=allow program='{exe_str}' enable=yes profile=any | Out-Null; \
         netsh advfirewall firewall add rule name='{rule}' dir=out action=allow program='{exe_str}' enable=yes profile=any | Out-Null"
    );
    let ps_cmd = format!(
        "Start-Process -FilePath 'powershell.exe' -Verb RunAs -Wait -WindowStyle Hidden -ArgumentList '-NoProfile','-WindowStyle','Hidden','-Command',\"{}\"",
        inner.replace('"', "`\"")
    );

    let out = Command::new("powershell")
        .args(["-NoProfile", "-WindowStyle", "Hidden", "-Command", &ps_cmd])
        .creation_flags(CREATE_NO_WINDOW)
        .output()
        .map_err(|e| e.to_string())?;

    if !out.status.success() {
        let err = String::from_utf8_lossy(&out.stderr).trim().to_string();
        return Err(if err.is_empty() {
            "Firewall permission was cancelled".to_string()
        } else {
            err
        });
    }
    Ok(is_firewall_rule_configured())
}

#[cfg(target_os = "windows")]
#[link(name = "kernel32")]
extern "system" {
    fn GetCurrentProcess() -> isize;
    fn GetCurrentProcessId() -> u32;
    fn SetProcessWorkingSetSize(h_process: isize, min_size: usize, max_size: usize) -> i32;
    fn CreateToolhelp32Snapshot(dw_flags: u32, th32_process_id: u32) -> isize;
    fn Process32FirstW(h_snapshot: isize, lppe: *mut ProcessEntry32W) -> i32;
    fn Process32NextW(h_snapshot: isize, lppe: *mut ProcessEntry32W) -> i32;
    fn OpenProcess(dw_desired_access: u32, b_inherit_handle: i32, dw_process_id: u32) -> isize;
    fn CloseHandle(h_object: isize) -> i32;
}

#[cfg(target_os = "windows")]
#[repr(C)]
struct ProcessEntry32W {
    dw_size: u32,
    cnt_usage: u32,
    th32_process_id: u32,
    th32_default_heap_id: usize,
    th32_module_id: u32,
    cnt_threads: u32,
    th32_parent_process_id: u32,
    pc_pri_class_base: i32,
    dw_flags: u32,
    sz_exe_file: [u16; 260],
}

/// Hints Windows to page out cold initialization pages from our process and its WebView2 child tree.
#[cfg(target_os = "windows")]
pub fn trim_working_set() {
    const TH32CS_SNAPPROCESS: u32 = 0x00000002;
    const PROCESS_SET_QUOTA: u32 = 0x0100;
    const PROCESS_QUERY_LIMITED_INFORMATION: u32 = 0x1000;

    unsafe {
        let proc_handle = GetCurrentProcess();
        let _ = SetProcessWorkingSetSize(proc_handle, usize::MAX, usize::MAX);

        let root_pid = GetCurrentProcessId();
        let snap = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0);
        if snap == -1 || snap == 0 {
            return;
        }

        let mut pairs: Vec<(u32, u32)> = Vec::new();
        let mut entry = std::mem::zeroed::<ProcessEntry32W>();
        entry.dw_size = std::mem::size_of::<ProcessEntry32W>() as u32;
        if Process32FirstW(snap, &mut entry) != 0 {
            loop {
                pairs.push((entry.th32_process_id, entry.th32_parent_process_id));
                if Process32NextW(snap, &mut entry) == 0 {
                    break;
                }
            }
        }
        let _ = CloseHandle(snap);

        // Collect direct and indirect child PIDs (msedgewebview2.exe processes spawned by this widget)
        let mut tree_pids = vec![root_pid];
        let mut idx = 0;
        while idx < tree_pids.len() {
            let parent = tree_pids[idx];
            for &(pid, ppid) in &pairs {
                if ppid == parent && !tree_pids.contains(&pid) {
                    tree_pids.push(pid);
                }
            }
            idx += 1;
        }

        for &pid in tree_pids.iter().skip(1) {
            let h = OpenProcess(PROCESS_SET_QUOTA | PROCESS_QUERY_LIMITED_INFORMATION, 0, pid);
            if h != 0 {
                let _ = SetProcessWorkingSetSize(h, usize::MAX, usize::MAX);
                let _ = CloseHandle(h);
            }
        }
    }
}

#[cfg(not(target_os = "windows"))]
pub fn trim_working_set() {}

#[cfg(not(target_os = "windows"))]
pub fn is_launch_on_startup_enabled() -> bool { false }
#[cfg(not(target_os = "windows"))]
pub fn set_launch_on_startup(_enabled: bool) -> Result<(), String> { Ok(()) }
#[cfg(not(target_os = "windows"))]
pub fn is_firewall_rule_configured() -> bool { true }
#[cfg(not(target_os = "windows"))]
pub fn allow_windows_firewall() -> Result<bool, String> { Ok(true) }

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
