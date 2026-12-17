use std::collections::HashMap;
use std::net::SocketAddr;
use std::sync::{Arc, Mutex};

use anyhow::Result;
use axum::{
    extract::{DefaultBodyLimit, Query, State, WebSocketUpgrade},
    http::StatusCode,
    response::Response,
    routing::{get, post},
    Json, Router,
};
use base64::{engine::general_purpose, Engine as _};
use chrono::Utc;
use futures_util::{SinkExt, StreamExt};
use tauri::{AppHandle, Emitter};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpStream;
use tokio::sync::{broadcast, mpsc};
use tracing::{info, warn};
use uuid::Uuid;

use crate::protocol::{
    AudioFormat, CustomAlert, HandshakeRequest, HandshakeResponse, PeerConfig, PeerInfo,
    WsMessage,
};
use crate::storage::{ConfigStore, HistoryAlert};

#[derive(Clone)]
pub struct HttpServer {
    config: Arc<ConfigStore>,
    message_handler: Arc<MessageHandler>,
    router: Router,
    shutdown_tx: Arc<Mutex<Option<broadcast::Sender<()>>>>,
}

impl HttpServer {
    pub async fn new(
        config: Arc<ConfigStore>,
        message_handler: Arc<MessageHandler>,
    ) -> Result<Self> {
        let router = Router::new()
            .route("/health", get(health_check))
            .route("/handshake", post(handshake))
            .route("/alert", post(receive_alert_http))
            .route("/house-update", post(receive_house_sync_http))
            .route("/peers", get(list_peers))
            .route("/alerts", get(list_alerts))
            .route("/ws", get(ws_handler))
            .layer(DefaultBodyLimit::max(32 * 1024 * 1024))
            .with_state(message_handler.clone());
        
        Ok(Self {
            config,
            message_handler,
            router,
            shutdown_tx: Arc::new(Mutex::new(None)),
        })
    }
    
    pub async fn start(&self) -> Result<()> {
        let config = self.config.load()?;
        let addr: SocketAddr = format!("0.0.0.0:{}", config.self_peer.api_port).parse()?;
        
        let (shutdown_tx, mut shutdown_rx) = broadcast::channel(1);
        self.shutdown_tx.lock().unwrap().replace(shutdown_tx);
        
        let listener = tokio::net::TcpListener::bind(addr).await?;
        info!("HTTP server listening on {}", addr);
        
        let router = self.router.clone();
        tokio::spawn(async move {
            axum::serve(listener, router)
                .with_graceful_shutdown(async move {
                    let _ = shutdown_rx.recv().await;
                })
                .await
                .ok();
        });
        
        Ok(())
    }
}

async fn health_check() -> &'static str {
    "OK"
}

async fn handshake(
    State(handler): State<Arc<MessageHandler>>,
    Json(req): Json<HandshakeRequest>,
) -> Result<Json<HandshakeResponse>, StatusCode> {
    let response = handler.handle_handshake(req).await;
    Ok(Json(response))
}

async fn receive_alert_http(
    State(handler): State<Arc<MessageHandler>>,
    Json(msg): Json<WsMessage>,
) -> Result<StatusCode, StatusCode> {
    handler.handle_incoming_ws_message(msg).await;
    Ok(StatusCode::OK)
}

async fn receive_house_sync_http(
    State(handler): State<Arc<MessageHandler>>,
    Json(msg): Json<WsMessage>,
) -> Result<StatusCode, StatusCode> {
    handler.handle_incoming_ws_message(msg).await;
    Ok(StatusCode::OK)
}

async fn list_peers(
    State(handler): State<Arc<MessageHandler>>,
) -> Result<Json<Vec<PeerInfo>>, StatusCode> {
    let peers = handler.get_peers().await;
    Ok(Json(peers))
}

async fn list_alerts(
    State(handler): State<Arc<MessageHandler>>,
) -> Result<Json<Vec<CustomAlert>>, StatusCode> {
    let alerts = handler.get_custom_alerts().await;
    Ok(Json(alerts))
}

async fn ws_handler(
    ws: WebSocketUpgrade,
    State(handler): State<Arc<MessageHandler>>,
    Query(params): Query<HashMap<String, String>>,
) -> Response {
    let peer_id = params.get("peer_id").and_then(|s| Uuid::parse_str(s).ok());
    let handler_clone = handler.clone();
    ws.on_upgrade(move |socket| async move {
        handler_clone.handle_ws(socket, peer_id).await;
    })
}

#[derive(Clone)]
pub struct WsServer {
    config: Arc<ConfigStore>,
    message_handler: Arc<MessageHandler>,
    shutdown_tx: Arc<Mutex<Option<broadcast::Sender<()>>>>,
}

impl WsServer {
    pub async fn new(
        config: Arc<ConfigStore>,
        message_handler: Arc<MessageHandler>,
    ) -> Result<Self> {
        Ok(Self {
            config,
            message_handler,
            shutdown_tx: Arc::new(Mutex::new(None)),
        })
    }
    
    pub async fn start(&self) -> Result<()> {
        // WS is handled via HTTP upgrade, so no separate server needed
        // This is kept for API compatibility
        info!("WebSocket server ready (handled via HTTP upgrade)");
        Ok(())
    }
}

#[derive(Clone)]
pub struct MessageHandler {
    config: Arc<ConfigStore>,
    audio: Arc<crate::audio::AudioManager>,
    app_handle: Arc<Mutex<Option<AppHandle>>>,
    peers: Arc<Mutex<HashMap<Uuid, PeerInfo>>>,
    peer_addrs: Arc<Mutex<HashMap<Uuid, (String, u16)>>>,
    custom_alerts: Arc<Mutex<HashMap<String, CustomAlert>>>,
    ws_senders: Arc<Mutex<HashMap<Uuid, mpsc::UnboundedSender<WsMessage>>>>,
    event_tx: Arc<Mutex<Option<broadcast::Sender<WsMessage>>>>,
}

impl MessageHandler {
    pub fn new(config: Arc<ConfigStore>, audio: Arc<crate::audio::AudioManager>) -> Self {
        let (event_tx, _) = broadcast::channel(100);
        
        Self {
            config,
            audio,
            app_handle: Arc::new(Mutex::new(None)),
            peers: Arc::new(Mutex::new(HashMap::new())),
            peer_addrs: Arc::new(Mutex::new(HashMap::new())),
            custom_alerts: Arc::new(Mutex::new(HashMap::new())),
            ws_senders: Arc::new(Mutex::new(HashMap::new())),
            event_tx: Arc::new(Mutex::new(Some(event_tx))),
        }
    }

    pub fn set_app_handle(&self, app: AppHandle) {
        *self.app_handle.lock().unwrap() = Some(app);
    }
    
    pub async fn handle_handshake(&self, req: HandshakeRequest) -> HandshakeResponse {
        // Verify house ID and PIN
        let config = self.config.load().unwrap_or_default();
        let Some(house) = config.house else {
            return HandshakeResponse {
                success: false,
                session_token: None,
                house_name: None,
                owner_peer_id: None,
                admin_peer_ids: vec![],
                members: vec![],
                custom_alerts: HashMap::new(),
                error: Some("No house configured".to_string()),
            };
        };
        
        if req.house_id != house.house_id {
            return HandshakeResponse {
                success: false,
                session_token: None,
                house_name: None,
                owner_peer_id: None,
                admin_peer_ids: vec![],
                members: vec![],
                custom_alerts: HashMap::new(),
                error: Some("Invalid house ID".to_string()),
            };
        }
        
        // Verify PIN hash (check against stored pin_hash, which uses house_id as salt)
        if req.pin_hash != house.pin_hash {
            return HandshakeResponse {
                success: false,
                session_token: None,
                house_name: None,
                owner_peer_id: None,
                admin_peer_ids: vec![],
                members: vec![],
                custom_alerts: HashMap::new(),
                error: Some("Invalid PIN".to_string()),
            };
        }
        
        let mut peers = self.get_peers().await;
        // Include self in handshake member list
        peers.push(PeerInfo {
            peer_id: config.self_peer.peer_id,
            peer_name: config.self_peer.peer_name.clone(),
            peer_type: config.self_peer.peer_type,
            api_port: config.self_peer.api_port,
            ws_port: config.self_peer.ws_port,
            last_seen: Utc::now(),
            is_online: true,
            is_self: false,
        });

        let custom_alerts = self.get_custom_alerts().await;
        let mut alerts_map = HashMap::new();
        for alert in custom_alerts {
            alerts_map.insert(alert.id.clone(), alert);
        }
        
        HandshakeResponse {
            success: true,
            session_token: Some(crate::protocol::generate_session_token()),
            house_name: Some(house.house_name),
            owner_peer_id: house.owner_peer_id,
            admin_peer_ids: house.admin_peer_ids,
            members: peers,
            custom_alerts: alerts_map,
            error: None,
        }
    }
    
    pub async fn handle_ws(
        &self,
        socket: axum::extract::ws::WebSocket,
        peer_id: Option<Uuid>,
    ) {
        let (tx, mut rx) = mpsc::unbounded_channel();
        
        if let Some(pid) = peer_id {
            self.ws_senders.lock().unwrap().insert(pid, tx.clone());
        }
        
        // Split the WebSocket into sender and receiver
        let (mut ws_sender, mut ws_receiver) = socket.split();
        
        let send_task = tokio::spawn(async move {
            while let Some(msg) = rx.recv().await {
                if let Ok(text) = serde_json::to_string(&msg) {
                    if ws_sender.send(axum::extract::ws::Message::Text(text)).await.is_err() {
                        break;
                    }
                }
            }
        });
        
        let handler_for_recv = self.clone();
        let recv_task = tokio::spawn(async move {
            while let Some(Ok(axum::extract::ws::Message::Text(text))) = ws_receiver.next().await {
                if let Ok(ws_msg) = serde_json::from_str::<WsMessage>(&text) {
                    handler_for_recv.handle_incoming_ws_message(ws_msg).await;
                }
            }
        });
        
        tokio::select! {
            _ = send_task => {}
            _ = recv_task => {}
        }
        
        if let Some(pid) = peer_id {
            self.ws_senders.lock().unwrap().remove(&pid);
        }
    }

    pub async fn handle_incoming_ws_message(&self, msg: WsMessage) {
        let cfg = self.config.load().unwrap_or_default();
        let Some(house) = &cfg.house else {
            return;
        };
        let volume = cfg.settings.volume;
        match msg {
            WsMessage::Alert {
                alert_id,
                alert_name,
                audio_data,
                sender_id,
                sender_name,
                house_id,
                urgent,
                duration_ms: _,
                timestamp,
                ..
            } => {
                if house_id.map_or(false, |hid| hid != house.house_id) {
                    warn!("Ignoring alert from different house {:?}", house_id);
                    return;
                }
                if sender_id != cfg.self_peer.peer_id && !cfg.known_peers.contains_key(&sender_id) {
                    warn!("Ignoring alert from unknown/non-member peer {}", sender_id);
                    return;
                }
                let is_urgent = urgent || alert_id == "urgent_10s";
                let should_play = cfg.settings.auto_play && !cfg.settings.muted && volume > 0.0;
                if should_play {
                    if is_urgent {
                        let app_opt = self.app_handle.lock().unwrap().clone();
                        if let Err(e) = self.audio.play_urgent_10s(volume, app_opt).await {
                            warn!("Failed to play urgent 10s alert: {}", e);
                        }
                    } else if audio_data.is_empty() {
                        if let Err(e) = self.audio.play_default(volume).await {
                            warn!("Failed to play default alert: {}", e);
                        }
                    } else {
                        let b64 = general_purpose::STANDARD.encode(&audio_data);
                        if let Err(e) = self.audio.play_base64(b64, volume).await {
                            warn!("Failed to play custom alert audio: {}", e);
                        }
                    }
                }
                self.emit_incoming_alert(HistoryAlert {
                    id: Uuid::new_v4().to_string(),
                    sender_id: sender_id.to_string(),
                    sender_name,
                    r#type: if is_urgent { "urgent" } else { "sound" }.to_string(),
                    label: if is_urgent { "Emergency".to_string() } else { alert_name },
                    timestamp: timestamp.to_rfc3339(),
                    audio_data: if audio_data.is_empty() {
                        None
                    } else {
                        Some(general_purpose::STANDARD.encode(&audio_data))
                    },
                });
            }
            WsMessage::VoiceClip {
                clip_id: _,
                audio_data,
                sender_id,
                sender_name,
                house_id,
                timestamp,
                ..
            } => {
                if house_id.map_or(false, |hid| hid != house.house_id) {
                    warn!("Ignoring voice clip from different house {:?}", house_id);
                    return;
                }
                if sender_id != cfg.self_peer.peer_id && !cfg.known_peers.contains_key(&sender_id) {
                    warn!("Ignoring voice clip from unknown/non-member peer {}", sender_id);
                    return;
                }
                let should_play = cfg.settings.auto_play && !cfg.settings.muted && volume > 0.0;
                let b64 = general_purpose::STANDARD.encode(&audio_data);
                if should_play {
                    if let Err(e) = self.audio.play_base64(b64.clone(), volume).await {
                        warn!("Failed to play voice clip: {}", e);
                    }
                }
                self.emit_incoming_alert(HistoryAlert {
                    id: Uuid::new_v4().to_string(),
                    sender_id: sender_id.to_string(),
                    sender_name,
                    r#type: "voice".to_string(),
                    label: "Voice Note".to_string(),
                    timestamp: timestamp.to_rfc3339(),
                    audio_data: Some(b64),
                });
            }
            hs @ WsMessage::HouseSync { .. } => {
                if let Ok(Some(updated)) = self.config.apply_remote_house_sync(&hs).await {
                    if let Some(app) = self.app_handle.lock().unwrap().as_ref() {
                        let _ = app.emit("house-synced", updated.house);
                    }
                }
            }
            _ => {}
        }
    }

    pub fn stop_urgent(&self) {
        let app_opt = self.app_handle.lock().unwrap().clone();
        self.audio.stop_urgent(app_opt.as_ref());
    }

    fn emit_incoming_alert(&self, alert: HistoryAlert) {
        if let Some(app) = self.app_handle.lock().unwrap().as_ref() {
            let _ = app.emit("incoming-alert", alert);
        }
    }
    
    pub async fn get_peers(&self) -> Vec<PeerInfo> {
        self.peers.lock().unwrap().values().cloned().collect()
    }
    
    pub async fn get_custom_alerts(&self) -> Vec<CustomAlert> {
        self.custom_alerts.lock().unwrap().values().cloned().collect()
    }
    
    pub async fn handle_peer_announced(&self, peer: PeerInfo, addr: String) {
        self.peers.lock().unwrap().insert(peer.peer_id, peer.clone());
        self.peer_addrs.lock().unwrap().insert(peer.peer_id, (addr.clone(), peer.api_port));

        if let Ok(mut cfg) = self.config.load() {
            let needs_save = match cfg.known_peers.get(&peer.peer_id) {
                Some(existing) => existing.api_addr != addr || existing.api_port != peer.api_port,
                None => true,
            };
            if needs_save {
                let existing_name = cfg
                    .known_peers
                    .get(&peer.peer_id)
                    .map(|p| p.peer_name.clone())
                    .filter(|n| !n.is_empty())
                    .unwrap_or_else(|| peer.peer_name.clone());
                cfg.known_peers.insert(
                    peer.peer_id,
                    PeerConfig {
                        peer_id: peer.peer_id,
                        peer_name: existing_name,
                        peer_type: peer.peer_type,
                        api_port: peer.api_port,
                        ws_port: peer.ws_port,
                        api_addr: addr,
                        last_seen: peer.last_seen,
                    },
                );
                let _ = self.config.save(&cfg);
            }
        }

        if let Some(app) = self.app_handle.lock().unwrap().as_ref() {
            let _ = app.emit("peer-announced", peer.clone());
            let _ = app.emit("peer-update", peer.clone());
        }
        self.broadcast(WsMessage::PeerJoined { peer }).await;
    }

    pub async fn handle_peer_offline(&self, peer_id: Uuid) {
        self.peers.lock().unwrap().remove(&peer_id);
        self.peer_addrs.lock().unwrap().remove(&peer_id);
        if let Some(app) = self.app_handle.lock().unwrap().as_ref() {
            let _ = app.emit("peer-offline", peer_id.to_string());
        }
    }
    
    pub async fn handle_peer_left(&self, peer_id: Uuid) {
        self.peers.lock().unwrap().remove(&peer_id);
        self.peer_addrs.lock().unwrap().remove(&peer_id);
        if let Ok(mut cfg) = self.config.load() {
            if cfg.known_peers.remove(&peer_id).is_some() {
                let _ = self.config.save(&cfg);
            }
        }
        if let Some(app) = self.app_handle.lock().unwrap().as_ref() {
            let _ = app.emit("peer-left", peer_id.to_string());
        }
        self.broadcast(WsMessage::PeerLeft { peer_id }).await;
    }
    
    pub async fn send_voice_clip(&self, target_peer_id: String, audio_data: String) -> Result<()> {
        let target_id = Uuid::parse_str(&target_peer_id)?;
        let (sender_id, sender_name, house_id) = self.get_self_identity();
        let msg = WsMessage::VoiceClip {
            clip_id: Uuid::new_v4().to_string(),
            audio_data: general_purpose::STANDARD.decode(audio_data)?,
            format: AudioFormat::Wav,
            duration_ms: 0,
            sender_id,
            sender_name,
            house_id,
            timestamp: Utc::now(),
            nonce: Uuid::new_v4().to_string(),
        };
        self.dispatch_to_peer(target_id, msg).await
    }
    
    pub async fn send_default_alert(&self, target_peer_id: String) -> Result<()> {
        let target_id = Uuid::parse_str(&target_peer_id)?;
        let (sender_id, sender_name, house_id) = self.get_self_identity();
        let msg = WsMessage::Alert {
            alert_id: "default".to_string(),
            alert_name: "Default Alert".to_string(),
            audio_data: vec![],
            format: AudioFormat::Wav,
            sender_id,
            sender_name,
            house_id,
            urgent: false,
            duration_ms: 0,
            timestamp: Utc::now(),
            nonce: Uuid::new_v4().to_string(),
        };
        let res = self.dispatch_to_peer(target_id, msg).await;
        if res.is_ok() && target_id != sender_id {
            let _ = self.config.increment_peer_ding_count(target_id).await;
        }
        res
    }

    pub async fn send_urgent_alert(&self, target_peer_id: String) -> Result<()> {
        let target_id = Uuid::parse_str(&target_peer_id)?;
        let (sender_id, sender_name, house_id) = self.get_self_identity();
        let msg = WsMessage::Alert {
            alert_id: "urgent_10s".to_string(),
            alert_name: "Emergency".to_string(),
            audio_data: vec![],
            format: AudioFormat::Wav,
            sender_id,
            sender_name,
            house_id,
            urgent: true,
            duration_ms: 10_000,
            timestamp: Utc::now(),
            nonce: Uuid::new_v4().to_string(),
        };
        self.dispatch_to_peer(target_id, msg).await
    }

    pub async fn broadcast_house_sync(&self, updated: &crate::protocol::AppConfig, plain_pin: Option<String>) {
        let Some(house) = &updated.house else { return };
        let sync = WsMessage::HouseSync {
            house_id: house.house_id,
            house_name: house.house_name.clone(),
            owner_peer_id: house.owner_peer_id.unwrap_or(updated.self_peer.peer_id),
            admin_peer_ids: house.admin_peer_ids.clone(),
            pin_hash: Some(house.pin_hash.clone()),
            plain_pin,
            sender_id: updated.self_peer.peer_id,
            timestamp: Utc::now(),
        };
        let addrs: Vec<(String, u16)> = {
            let peer_addrs = self.peer_addrs.lock().unwrap();
            updated
                .known_peers
                .iter()
                .map(|(id, p)| peer_addrs.get(id).cloned().unwrap_or_else(|| (p.api_addr.clone(), p.api_port)))
                .collect()
        };
        for (ip, port) in addrs {
            if !ip.is_empty() {
                let _ = send_http_json_post(&ip, port, "/house-update", &sync).await;
            }
        }
    }
    
    pub async fn send_custom_alert(&self, target_peer_id: String, alert_id: String) -> Result<()> {
        let target_id = Uuid::parse_str(&target_peer_id)?;
        let (sender_id, sender_name, house_id) = self.get_self_identity();
        let cfg_alert = self
            .config
            .load()
            .ok()
            .and_then(|c| c.custom_alerts.get(&alert_id).cloned());
        let mem_alert = self.custom_alerts.lock().unwrap().get(&alert_id).cloned();
        let alert = cfg_alert
            .or(mem_alert)
            .ok_or_else(|| anyhow::anyhow!("Custom alert not found: {}", alert_id))?;

        let msg = WsMessage::Alert {
            alert_id: alert.id.clone(),
            alert_name: alert.name.clone(),
            audio_data: alert.audio_data.clone(),
            format: alert.format,
            sender_id,
            sender_name,
            house_id,
            urgent: false,
            duration_ms: 0,
            timestamp: Utc::now(),
            nonce: Uuid::new_v4().to_string(),
        };
        let res = self.dispatch_to_peer(target_id, msg).await;
        if res.is_ok() && target_id != sender_id {
            let _ = self.config.increment_peer_ding_count(target_id).await;
        }
        res
    }

    async fn dispatch_to_peer(&self, target_id: Uuid, msg: WsMessage) -> Result<()> {
        let self_id = self.get_self_identity().0;
        if target_id == self_id {
            let handler = self.clone();
            tauri::async_runtime::spawn(async move {
                handler.handle_incoming_ws_message(msg).await;
            });
            return Ok(());
        }

        let peer_name = self
            .config
            .load()
            .ok()
            .and_then(|c| c.known_peers.get(&target_id).map(|p| p.peer_name.clone()));

        if let Some(sender) = self.ws_senders.lock().unwrap().get(&target_id).cloned() {
            if sender.send(msg.clone()).is_ok() {
                return Ok(());
            }
        }
        // Fallback: deliver directly via HTTP POST /alert to peer's LAN address
        let addr_opt = self
            .peer_addrs
            .lock()
            .unwrap()
            .get(&target_id)
            .cloned()
            .or_else(|| {
                self.config.load().ok().and_then(|c| {
                    c.known_peers
                        .get(&target_id)
                        .map(|p| (p.api_addr.clone(), p.api_port))
                })
            });

        let (ip, port) = addr_opt.ok_or_else(|| {
            let label = peer_name.as_deref().unwrap_or("Device");
            anyhow::anyhow!("{} is offline", label)
        })?;

        send_http_json_post(&ip, port, "/alert", &msg)
            .await
            .map_err(|err| anyhow::anyhow!("{}", friendly_network_error(&err, peer_name.as_deref())))?;
        Ok(())
    }
    
    fn get_self_identity(&self) -> (Uuid, String, Option<Uuid>) {
        if let Ok(cfg) = self.config.load() {
            (cfg.self_peer.peer_id, cfg.self_peer.peer_name, cfg.house.map(|h| h.house_id))
        } else {
            (Uuid::nil(), "Ding Peer".to_string(), None)
        }
    }
    
    async fn broadcast(&self, msg: WsMessage) {
        if let Some(tx) = self.event_tx.lock().unwrap().as_ref() {
            let _ = tx.send(msg);
        }
    }
}

pub fn friendly_network_error(err: &anyhow::Error, peer_name: Option<&str>) -> String {
    let msg = err.to_string().to_lowercase();
    let label = peer_name.filter(|s| !s.is_empty()).unwrap_or("Device");
    if msg.contains("timed out")
        || msg.contains("refused")
        || msg.contains("unreachable")
        || msg.contains("reset")
        || msg.contains("offline")
        || msg.contains("no network address")
        || msg.contains("failed to connect")
    {
        format!("{} is offline", label)
    } else {
        err.to_string()
    }
}

pub async fn send_http_json_post<T: serde::Serialize>(
    host: &str,
    port: u16,
    path: &str,
    payload: &T,
) -> Result<String> {
    if host.trim().is_empty() {
        anyhow::bail!("Device is offline");
    }
    let body = serde_json::to_string(payload)?;
    let addr = format!("{}:{}", host, port);
    let io_future = async {
        let mut stream = tokio::time::timeout(
            std::time::Duration::from_millis(1200),
            TcpStream::connect(&addr),
        )
        .await
        .map_err(|_| anyhow::anyhow!("Timed out connecting to {}", addr))??;
        let request = format!(
            "POST {} HTTP/1.1\r\nHost: {}\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}",
            path, addr, body.len(), body
        );
        stream.write_all(request.as_bytes()).await?;
        stream.flush().await?;

        let mut response = Vec::new();
        stream.read_to_end(&mut response).await?;
        Ok::<String, anyhow::Error>(String::from_utf8_lossy(&response).to_string())
    };

    let text = tokio::time::timeout(std::time::Duration::from_secs(4), io_future)
        .await
        .map_err(|_| anyhow::anyhow!("Timed out connecting to {}", addr))??;

    let status_line = text.lines().next().unwrap_or("");
    let status_code = status_line
        .split_whitespace()
        .nth(1)
        .and_then(|s| s.parse::<u16>().ok())
        .unwrap_or(0);
    if status_code >= 400 || status_code == 0 {
        anyhow::bail!("HTTP POST {} to {} failed ({}): {}", path, addr, status_line, text);
    }

    if let Some((_headers, resp_body)) = text.split_once("\r\n\r\n") {
        Ok(resp_body.to_string())
    } else {
        Ok(text)
    }
}
