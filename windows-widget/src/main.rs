#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

use std::sync::{
    atomic::{AtomicBool, Ordering},
    Arc, Mutex,
};
use std::time::Duration;

use tauri::{
    menu::{Menu, MenuItem},
    tray::{TrayIconBuilder, TrayIconEvent},
    AppHandle, Manager,
};
use tokio::sync::broadcast;
use tracing::{error, info, warn};

// Use the library crate
use alert_widget::{
    discovery::{DiscoveryService, PeerInfo as DiscoveryPeerInfo},
    messaging::{HttpServer, WsServer, MessageHandler},
    audio::AudioManager,
    storage::{ConfigStore, AppConfig, CustomAlert, HistoryAlert, HouseCreateResult, HouseJoinResult, WifiInfo},
    platform::{
        setup_window_vibrancy,
        windows::{
            allow_windows_firewall, is_firewall_rule_configured, is_launch_on_startup_enabled,
            send_to_desktop_bottom, set_launch_on_startup, set_widget_always_on_top,
            trim_working_set, update_acrylic_tint,
        },
    },
};

static ALLOW_EXIT: AtomicBool = AtomicBool::new(false);

#[derive(Clone)]
struct AppState {
    discovery: Arc<DiscoveryService>,
    http_server: Arc<HttpServer>,
    ws_server: Arc<WsServer>,
    audio: Arc<AudioManager>,
    config: Arc<ConfigStore>,
    message_handler: Arc<MessageHandler>,
    shutdown_tx: Arc<Mutex<Option<broadcast::Sender<()>>>>,
    always_on_top: Arc<AtomicBool>,
}

// Implement Send + Sync for AppState to work with Tauri State
unsafe impl Send for AppState {}
unsafe impl Sync for AppState {}

impl AppState {
    async fn new(app: &AppHandle) -> Result<Self, Box<dyn std::error::Error>> {
        let config = Arc::new(ConfigStore::new(app)?);
        let audio = Arc::new(AudioManager::new(config.clone())?);
        let message_handler = Arc::new(MessageHandler::new(config.clone(), audio.clone()));
        
        let (shutdown_tx, _) = broadcast::channel(1);
        let shutdown_tx = Arc::new(Mutex::new(Some(shutdown_tx)));
        
        let discovery = Arc::new(DiscoveryService::new(
            config.clone(),
            message_handler.clone(),
        ).await?);
        
        let http_server = Arc::new(HttpServer::new(
            config.clone(),
            message_handler.clone(),
        ).await?);
        
        let ws_server = Arc::new(WsServer::new(
            config.clone(),
            message_handler.clone(),
        ).await?);
        
        let initial_on_top = config
            .load()
            .map(|c| c.settings.always_on_top)
            .unwrap_or(false);

        Ok(Self {
            discovery,
            http_server,
            ws_server,
            audio,
            config,
            message_handler,
            shutdown_tx,
            always_on_top: Arc::new(AtomicBool::new(initial_on_top)),
        })
    }
    
    async fn start_services(&self) -> Result<(), Box<dyn std::error::Error>> {
        self.discovery.start().await?;
        self.http_server.start().await?;
        self.ws_server.start().await?;
        Ok(())
    }
    
    async fn shutdown(&self) {
        if let Some(tx) = self.shutdown_tx.lock().unwrap().take() {
            let _ = tx.send(());
        }
    }
}

#[tauri::command]
async fn load_config(state: tauri::State<'_, AppState>) -> Result<AppConfig, String> {
    state.config.load().map_err(|e| e.to_string())
}

#[tauri::command]
async fn save_config(state: tauri::State<'_, AppState>, config: AppConfig) -> Result<(), String> {
    state.config.save(&config).map_err(|e| e.to_string())
}

#[tauri::command]
async fn scan_wifi(state: tauri::State<'_, AppState>) -> Result<WifiInfo, String> {
    state.discovery.scan_wifi().await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn discover_peers(state: tauri::State<'_, AppState>, timeout_ms: u64) -> Result<Vec<DiscoveryPeerInfo>, String> {
    state.discovery.discover_peers(timeout_ms).await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn announce_house(state: tauri::State<'_, AppState>) -> Result<(), String> {
    state.discovery.announce().await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn create_house(
    state: tauri::State<'_, AppState>,
    house_name: String,
    pin: String,
    device_name: String,
) -> Result<HouseCreateResult, String> {
    let _ = state.discovery.send_goodbye().await;
    state.discovery.clear_discovered_peers();
    let result = state
        .config
        .create_house(house_name, pin, device_name)
        .await
        .map_err(|e| e.to_string())?;
    state.discovery.trigger_presence_burst().await;
    Ok(result)
}

#[tauri::command]
async fn join_house(
    state: tauri::State<'_, AppState>,
    pin: String,
    device_name: String,
    preferred_house_id: Option<String>,
) -> Result<HouseJoinResult, String> {
    let clean_pin = pin.trim().to_string();
    let clean_name = device_name.trim().to_string();

    // Always perform a fresh UDP discovery scan so newly created houses / updated IPs are seen
    let mut candidates = state.discovery.discover_peers(1400).await.unwrap_or_default();
    for known in state.discovery.get_known_peers() {
        if !candidates.iter().any(|p| p.peer_id == known.peer_id) {
            candidates.push(known);
        }
    }
    candidates.sort_by(|a, b| b.last_seen.cmp(&a.last_seen));

    if candidates.is_empty() {
        return Err("No household devices found on Wi-Fi. Click Scan Network or create a new house.".to_string());
    }

    let cfg = state.config.load().map_err(|e| e.to_string())?;

    // Group candidates by house_id preserving newest-first order
    let mut house_ids: Vec<uuid::Uuid> = Vec::new();
    for p in &candidates {
        if !house_ids.contains(&p.house_id) {
            house_ids.push(p.house_id);
        }
    }

    let preferred_uuid = preferred_house_id
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .and_then(|s| uuid::Uuid::parse_str(s).ok());

    let house_order: Vec<uuid::Uuid> = match preferred_uuid {
        Some(pref) if house_ids.contains(&pref) => vec![pref],
        _ => house_ids,
    };

    let mut last_error: Option<String> = None;
    for h_id in house_order {
        let group_peers: Vec<DiscoveryPeerInfo> = candidates
            .iter()
            .filter(|p| p.house_id == h_id)
            .cloned()
            .collect();

        for target in &group_peers {
            let pin_hash = alert_widget::protocol::hash_pin(
                &clean_pin,
                &target.house_id,
                target.house_id.as_bytes(),
            );
            let req = alert_widget::protocol::HandshakeRequest {
                house_id: target.house_id,
                peer_id: cfg.self_peer.peer_id,
                peer_name: clean_name.clone(),
                peer_type: cfg.self_peer.peer_type,
                pin_hash,
                timestamp: chrono::Utc::now(),
                nonce: uuid::Uuid::new_v4().to_string(),
            };

            let host = target.api_addr.to_string();
            let raw_resp = match alert_widget::messaging::send_http_json_post(
                &host,
                target.api_port,
                "/handshake",
                &req,
            )
            .await
            {
                Ok(raw) => raw,
                Err(e) => {
                    last_error = Some(alert_widget::messaging::friendly_network_error(
                        &e,
                        Some(&target.peer_name),
                    ));
                    continue;
                }
            };

            let resp: alert_widget::protocol::HandshakeResponse =
                match serde_json::from_str(&raw_resp) {
                    Ok(r) => r,
                    Err(e) => {
                        last_error = Some(format!("Invalid handshake response: {}", e));
                        continue;
                    }
                };

            if !resp.success {
                last_error = Some(resp.error.unwrap_or_else(|| "Invalid PIN".to_string()));
                // This house explicitly rejected the PIN; stop checking other peers in the same house
                break;
            }

            let house_name = resp.house_name.unwrap_or_else(|| target.house_name.clone());
            let owner_peer_id = resp.owner_peer_id.or(target.owner_peer_id);
            let admin_peer_ids = if !resp.admin_peer_ids.is_empty() {
                resp.admin_peer_ids
            } else {
                target.admin_peer_ids.clone()
            };

            let result = state
                .config
                .save_joined_house(
                    target.house_id,
                    house_name,
                    clean_pin,
                    clean_name,
                    group_peers,
                    owner_peer_id,
                    admin_peer_ids,
                )
                .await
                .map_err(|e| e.to_string())?;

            state.discovery.trigger_presence_burst().await;
            return Ok(result);
        }
    }

    Err(last_error.unwrap_or_else(|| "Invalid PIN".to_string()))
}

#[tauri::command]
async fn change_pin(state: tauri::State<'_, AppState>, new_pin: String) -> Result<(), String> {
    let updated = state
        .config
        .change_pin(new_pin.clone())
        .await
        .map_err(|e| e.to_string())?;
    state
        .message_handler
        .broadcast_house_sync(&updated, Some(new_pin))
        .await;
    Ok(())
}

#[tauri::command]
async fn update_self_name(state: tauri::State<'_, AppState>, name: String) -> Result<(), String> {
    state.config.update_self_name(name).await.map_err(|e| e.to_string())?;
    let _ = state.discovery.announce().await;
    Ok(())
}

#[tauri::command]
async fn rename_peer(state: tauri::State<'_, AppState>, peer_id: String, name: String) -> Result<(), String> {
    state.config.rename_peer(peer_id, name).await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn remove_peer(state: tauri::State<'_, AppState>, peer_id: String) -> Result<(), String> {
    state.config.remove_peer(peer_id).await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn rename_house(state: tauri::State<'_, AppState>, house_name: String) -> Result<(), String> {
    let updated = state
        .config
        .rename_house(house_name)
        .await
        .map_err(|e| e.to_string())?;
    state.message_handler.broadcast_house_sync(&updated, None).await;
    state.discovery.trigger_presence_burst().await;
    Ok(())
}

#[tauri::command]
async fn toggle_peer_admin(state: tauri::State<'_, AppState>, peer_id: String) -> Result<AppConfig, String> {
    let peer_uuid = uuid::Uuid::parse_str(&peer_id).map_err(|e| e.to_string())?;
    let updated = state
        .config
        .toggle_peer_admin(peer_uuid)
        .await
        .map_err(|e| e.to_string())?;
    state.message_handler.broadcast_house_sync(&updated, None).await;
    state.discovery.trigger_presence_burst().await;
    Ok(updated)
}

#[tauri::command]
async fn switch_house(state: tauri::State<'_, AppState>, house_id: String) -> Result<AppConfig, String> {
    let target_id = uuid::Uuid::parse_str(&house_id).map_err(|e| e.to_string())?;
    let _ = state.discovery.send_goodbye().await;
    state.discovery.clear_discovered_peers();
    let switched = state
        .config
        .switch_house(target_id)
        .await
        .map_err(|e| e.to_string())?
        .ok_or_else(|| "Saved house not found".to_string())?;
    state.discovery.trigger_presence_burst().await;
    Ok(switched.0)
}

#[tauri::command]
async fn prepare_add_another_house(state: tauri::State<'_, AppState>) -> Result<(), String> {
    let _ = state.discovery.send_goodbye().await;
    state.discovery.clear_discovered_peers();
    state
        .config
        .prepare_add_another_house()
        .await
        .map_err(|e| e.to_string())
}

#[tauri::command]
async fn forget_saved_house(state: tauri::State<'_, AppState>, house_id: String) -> Result<AppConfig, String> {
    let target_id = uuid::Uuid::parse_str(&house_id).map_err(|e| e.to_string())?;
    if let Ok(cfg) = state.config.load() {
        if cfg.house.as_ref().map(|h| h.house_id) == Some(target_id) {
            let _ = state.discovery.send_goodbye().await;
            state.discovery.clear_discovered_peers();
        }
    }
    let updated = state
        .config
        .forget_saved_house(target_id)
        .await
        .map_err(|e| e.to_string())?;
    state.discovery.trigger_presence_burst().await;
    Ok(updated)
}

#[tauri::command]
async fn set_pinned_quick_peer(state: tauri::State<'_, AppState>, peer_id: Option<String>) -> Result<(), String> {
    let parsed = match peer_id {
        Some(s) if !s.trim().is_empty() => Some(uuid::Uuid::parse_str(&s).map_err(|e| e.to_string())?),
        _ => None,
    };
    state
        .config
        .set_pinned_quick_peer(parsed)
        .await
        .map_err(|e| e.to_string())
}

#[tauri::command]
async fn set_tutorial_completed(state: tauri::State<'_, AppState>, completed: bool) -> Result<(), String> {
    state
        .config
        .set_tutorial_completed(completed)
        .await
        .map_err(|e| e.to_string())
}

#[tauri::command]
async fn get_online_peer_ids(state: tauri::State<'_, AppState>) -> Result<Vec<String>, String> {
    Ok(state
        .discovery
        .get_known_peers()
        .into_iter()
        .map(|p| p.peer_id.to_string())
        .collect())
}

#[tauri::command]
async fn leave_house(state: tauri::State<'_, AppState>) -> Result<(), String> {
    let _ = state.discovery.send_goodbye().await;
    state.discovery.clear_discovered_peers();
    state.config.leave_house().await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn update_behavior_settings(
    app: AppHandle,
    state: tauri::State<'_, AppState>,
    auto_play: bool,
    show_notifications: bool,
    always_on_top: bool,
    muted: bool,
) -> Result<(), String> {
    state
        .config
        .update_behavior_settings(auto_play, show_notifications, always_on_top, muted)
        .await
        .map_err(|e| e.to_string())?;

    state.always_on_top.store(always_on_top, Ordering::Relaxed);
    if let Some(window) = app.get_webview_window("main") {
        set_widget_always_on_top(&window, always_on_top);
    }
    Ok(())
}

#[derive(serde::Serialize)]
#[serde(rename_all = "camelCase")]
struct SystemIntegrationStatus {
    launch_on_startup: bool,
    firewall_allowed: bool,
    exe_path: String,
    is_dev_build: bool,
}

#[tauri::command]
async fn get_system_integration_status() -> Result<SystemIntegrationStatus, String> {
    let exe_path = std::env::current_exe()
        .map(|p| p.to_string_lossy().to_string())
        .unwrap_or_default();
    let is_dev_build = cfg!(debug_assertions);
    Ok(SystemIntegrationStatus {
        launch_on_startup: is_launch_on_startup_enabled(),
        firewall_allowed: is_firewall_rule_configured(),
        exe_path,
        is_dev_build,
    })
}

#[tauri::command]
async fn toggle_launch_on_startup(enabled: bool) -> Result<bool, String> {
    set_launch_on_startup(enabled)?;
    Ok(is_launch_on_startup_enabled())
}

#[tauri::command]
async fn allow_firewall_access() -> Result<bool, String> {
    tokio::task::spawn_blocking(allow_windows_firewall)
        .await
        .map_err(|e| e.to_string())?
}

#[tauri::command]
async fn start_recording(state: tauri::State<'_, AppState>, target_peer_id: String) -> Result<(), String> {
    state.audio.start_recording(target_peer_id).await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn stop_recording(state: tauri::State<'_, AppState>, target_peer_id: String) -> Result<String, String> {
    state.audio.stop_recording(target_peer_id).await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn send_voice_clip(
    state: tauri::State<'_, AppState>,
    target_peer_id: String,
    audio_data: String,
) -> Result<(), String> {
    state.message_handler.send_voice_clip(target_peer_id, audio_data).await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn send_default_alert(state: tauri::State<'_, AppState>, target_peer_id: String) -> Result<(), String> {
    state.message_handler.send_default_alert(target_peer_id).await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn send_urgent_alert(state: tauri::State<'_, AppState>, target_peer_id: String) -> Result<(), String> {
    state.message_handler.send_urgent_alert(target_peer_id).await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn stop_urgent_playback(state: tauri::State<'_, AppState>) -> Result<(), String> {
    state.message_handler.stop_urgent();
    Ok(())
}

#[tauri::command]
async fn play_urgent_sound(app: AppHandle, state: tauri::State<'_, AppState>, volume: f32) -> Result<(), String> {
    state.audio.play_urgent_10s(volume, Some(app)).await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn send_custom_alert(
    state: tauri::State<'_, AppState>,
    target_peer_id: String,
    alert_id: String,
) -> Result<(), String> {
    state.message_handler.send_custom_alert(target_peer_id, alert_id).await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn play_audio(state: tauri::State<'_, AppState>, audio_data: String, volume: f32) -> Result<(), String> {
    state.audio.play_base64(audio_data, volume).await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn play_default_sound(state: tauri::State<'_, AppState>, volume: f32) -> Result<(), String> {
    state.audio.play_default(volume).await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn set_volume(state: tauri::State<'_, AppState>, volume: f32) -> Result<(), String> {
    state.config.set_volume(volume).await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn update_appearance(
    app: AppHandle,
    state: tauri::State<'_, AppState>,
    glass_blur: u32,
    glass_darkness: f32,
    accent_color: String,
    card_density: String,
    glass_style: Option<String>,
) -> Result<(), String> {
    state
        .config
        .update_appearance(glass_blur, glass_darkness, accent_color, card_density, glass_style)
        .await
        .map_err(|e| e.to_string())?;

    if let Some(window) = app.get_webview_window("main") {
        let _ = update_acrylic_tint(&window, glass_blur, glass_darkness);
    }
    Ok(())
}

#[tauri::command]
fn quit_app(app: AppHandle) {
    ALLOW_EXIT.store(true, Ordering::SeqCst);
    app.exit(0);
}

#[tauri::command]
async fn add_custom_alert(
    state: tauri::State<'_, AppState>,
    peer_id: String,
    name: String,
    audio_data: String,
    format: String,
) -> Result<CustomAlert, String> {
    state.config.add_custom_alert(peer_id, name, audio_data, format).await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn delete_custom_alert(state: tauri::State<'_, AppState>, alert_id: String) -> Result<(), String> {
    state.config.delete_custom_alert(alert_id).await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn load_alert_history(state: tauri::State<'_, AppState>) -> Result<Vec<HistoryAlert>, String> {
    state.config.load_alert_history().map_err(|e| e.to_string())
}

#[tauri::command]
async fn save_alert_history(state: tauri::State<'_, AppState>, history: Vec<HistoryAlert>) -> Result<(), String> {
    state.config.save_alert_history(&history).map_err(|e| e.to_string())
}

#[tauri::command]
async fn set_window_size(
    app: AppHandle,
    width: u32,
    height: u32,
) -> Result<(), String> {
    if let Some(window) = app.get_webview_window("main") {
        window.set_size(tauri::Size::Logical(tauri::LogicalSize {
            width: width as f64,
            height: height as f64,
        })).map_err(|e| e.to_string())?;
    }
    Ok(())
}

#[tauri::command]
async fn save_window_size(
    state: tauri::State<'_, AppState>,
    width: u32,
    height: u32,
) -> Result<(), String> {
    state.config.save_window_size(width, height).map_err(|e| e.to_string())
}

// Configure window as frameless with Mica/Acrylic after app creation
#[cfg(target_os = "windows")]
fn configure_main_window(window: &tauri::WebviewWindow) {
    let _ = window.set_decorations(false);
    let _ = window.set_shadow(false);
    let _ = window.set_maximizable(false);
    let _ = window.set_minimizable(false);
    let _ = window.set_always_on_top(false);
    let _ = window.unmaximize();
    let _ = window.set_skip_taskbar(true);
    setup_window_vibrancy(window);
    send_to_desktop_bottom(window);
}

fn main() {
    // Use a minimal 2-thread Tokio runtime with compact 512KB thread stacks to reduce RAM.
    if let Ok(rt) = tokio::runtime::Builder::new_multi_thread()
        .worker_threads(2)
        .thread_stack_size(512 * 1024)
        .enable_all()
        .build()
    {
        tauri::async_runtime::set(rt.handle().clone());
        std::mem::forget(rt);
    }

    tauri::Builder::default()
        .plugin(tauri_plugin_shell::init())
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_fs::init())
        .plugin(tauri_plugin_notification::init())
        .plugin(tauri_plugin_opener::init())
        .plugin(tauri_plugin_single_instance::init(|app, _args, _cwd| {
            if let Some(window) = app.get_webview_window("main") {
                let _ = window.set_focus();
                let _ = window.unminimize();
                let _ = window.show();
            }
        }))
        .plugin(tauri_plugin_clipboard_manager::init())
        .plugin(tauri_plugin_window_state::Builder::new().build())
        .setup(|app| {
            let handle = app.handle().clone();
            
            // Setup system tray
            let show_item = MenuItem::with_id(&handle, "show", "Show Widget", true, None::<&str>)?;
            let quit_item = MenuItem::with_id(&handle, "quit", "Quit", true, None::<&str>)?;
            let menu = Menu::with_items(&handle, &[&show_item, &quit_item])?;
            
            let _tray = TrayIconBuilder::new()
                .icon(handle.default_window_icon().unwrap().clone())
                .menu(&menu)
                .on_menu_event(move |app, event| match event.id.as_ref() {
                    "show" => {
                        if let Some(window) = app.get_webview_window("main") {
                            let _ = window.show();
                            let _ = window.set_focus();
                        }
                    }
                    "quit" => {
                        ALLOW_EXIT.store(true, Ordering::SeqCst);
                        app.exit(0);
                    }
                    _ => {}
                })
                .on_tray_icon_event(|tray, event| {
                    if let TrayIconEvent::DoubleClick { .. } = event {
                        if let Some(window) = tray.app_handle().get_webview_window("main") {
                            let _ = window.show();
                            let _ = window.set_focus();
                        }
                    }
                })
                .build(&handle)?;
            
            // Initialize app state
            let runtime = tauri::async_runtime::handle(); let _guard = runtime.inner().enter();
            let state = runtime.block_on(async {
                AppState::new(&handle).await.expect("Failed to initialize app state")
            });
            
            // Start services
            state.message_handler.set_app_handle(handle.clone());
            runtime.block_on(async {
                state.start_services().await.expect("Failed to start services");
            });
            
            // Manage state
            app.manage(state.clone());
            
            // Configure main window as frameless with blur
            if let Some(window) = app.get_webview_window("main") {
                #[cfg(target_os = "windows")]
                {
                    configure_main_window(&window);
                    if is_launch_on_startup_enabled() {
                        // Refresh startup registry path silently if the exe moved
                        let _ = set_launch_on_startup(true);
                    }
                    if let Ok(cfg) = state.config.load() {
                        let _ = update_acrylic_tint(
                            &window,
                            cfg.settings.glass_blur,
                            cfg.settings.glass_darkness,
                        );
                        set_widget_always_on_top(&window, cfg.settings.always_on_top);
                    }
                }
            }
            
            // Load window size
            let app_handle = handle.clone();
            let config_store = state.config.clone();
            runtime.spawn(async move {
                tokio::time::sleep(Duration::from_millis(500)).await;
                if let Some(window) = app_handle.get_webview_window("main") {
                    if let Ok((w, h)) = config_store.load_window_size() {
                        let _ = window.set_size(tauri::Size::Logical(tauri::LogicalSize {
                            width: w as f64,
                            height: h as f64,
                        }));
                    }
                    let on_top = config_store
                        .load()
                        .map(|c| c.settings.always_on_top)
                        .unwrap_or(false);
                    set_widget_always_on_top(&window, on_top);
                }
                trim_working_set();
                let mut interval = tokio::time::interval(Duration::from_secs(300));
                loop {
                    interval.tick().await;
                    // Only trim when hidden to tray so visible widget buttons never wake from cold paging
                    let is_visible = app_handle
                        .get_webview_window("main")
                        .and_then(|w| w.is_visible().ok())
                        .unwrap_or(true);
                    if !is_visible {
                        trim_working_set();
                    }
                }
            });
            
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            load_config,
            save_config,
            scan_wifi,
            discover_peers,
            announce_house,
            create_house,
            join_house,
            change_pin,
            update_self_name,
            rename_peer,
            remove_peer,
            rename_house,
            toggle_peer_admin,
            switch_house,
            prepare_add_another_house,
            forget_saved_house,
            set_pinned_quick_peer,
            set_tutorial_completed,
            get_online_peer_ids,
            leave_house,
            update_behavior_settings,
            get_system_integration_status,
            toggle_launch_on_startup,
            allow_firewall_access,
            start_recording,
            stop_recording,
            send_voice_clip,
            send_default_alert,
            send_urgent_alert,
            stop_urgent_playback,
            play_urgent_sound,
            send_custom_alert,
            play_audio,
            play_default_sound,
            set_volume,
            update_appearance,
            add_custom_alert,
            delete_custom_alert,
            load_alert_history,
            save_alert_history,
            set_window_size,
            save_window_size,
            quit_app,
        ])
        .on_window_event(|window, event| {
            match event {
                tauri::WindowEvent::CloseRequested { api, .. } => {
                    // Hide instead of close and reclaim idle working set
                    let _ = window.hide();
                    trim_working_set();
                    api.prevent_close();
                }
                tauri::WindowEvent::Focused(_) => {
                    #[cfg(target_os = "windows")]
                    {
                        let floating = window
                            .app_handle()
                            .try_state::<AppState>()
                            .map(|s| s.always_on_top.load(Ordering::Relaxed))
                            .unwrap_or(false);
                        if !floating {
                            if let Some(wv) = window.app_handle().get_webview_window(window.label()) {
                                send_to_desktop_bottom(&wv);
                            }
                        }
                    }
                }
                _ => {}
            }
        })
        .build(tauri::generate_context!())
        .expect("Error while building tauri application")
        .run(|_app_handle, event| {
            if let tauri::RunEvent::ExitRequested { api, .. } = event {
                if !ALLOW_EXIT.load(Ordering::SeqCst) {
                    api.prevent_exit();
                }
            }
        });
}



