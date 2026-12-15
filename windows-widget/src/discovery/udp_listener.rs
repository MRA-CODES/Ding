use std::collections::HashMap;
use std::net::{IpAddr, Ipv4Addr, SocketAddr, UdpSocket};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use std::net::ToSocketAddrs;

use anyhow::Result;
use chrono::{DateTime, Utc};
use serde::{Deserialize, Serialize};
use tokio::sync::broadcast;
use tracing::{info, warn};
use uuid::Uuid;

use crate::protocol::{DiscoveryMessage, PeerType, PeerInfo as ProtocolPeerInfo, DISCOVERY_PORT, DISCOVERY_BROADCAST_ADDR};
use crate::messaging::MessageHandler;
use crate::storage::ConfigStore;
use crate::storage;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PeerInfo {
    pub peer_id: Uuid,
    pub peer_name: String,
    pub peer_type: PeerType,
    pub api_port: u16,
    pub ws_port: u16,
    pub api_addr: IpAddr,
    pub last_seen: DateTime<Utc>,
    pub house_id: Uuid,
    pub house_name: String,
}

impl From<PeerInfo> for ProtocolPeerInfo {
    fn from(p: PeerInfo) -> Self {
        Self {
            peer_id: p.peer_id,
            peer_name: p.peer_name,
            peer_type: p.peer_type,
            api_port: p.api_port,
            ws_port: p.ws_port,
            last_seen: p.last_seen,
            is_online: true,
            is_self: false,
        }
    }
}

pub struct DiscoveryService {
    config: Arc<ConfigStore>,
    message_handler: Arc<MessageHandler>,
    socket: Arc<Mutex<Option<UdpSocket>>>,
    known_peers: Arc<Mutex<HashMap<Uuid, PeerInfo>>>,
    shutdown_tx: Arc<Mutex<Option<broadcast::Sender<()>>>>,
}

impl DiscoveryService {
    pub async fn new(
        config: Arc<ConfigStore>,
        message_handler: Arc<MessageHandler>,
    ) -> Result<Self> {
        Ok(Self {
            config,
            message_handler,
            socket: Arc::new(Mutex::new(None)),
            known_peers: Arc::new(Mutex::new(HashMap::new())),
            shutdown_tx: Arc::new(Mutex::new(None)),
        })
    }
    
    pub async fn start(&self) -> Result<()> {
        let udp_socket = UdpSocket::bind(("0.0.0.0", DISCOVERY_PORT))?;
        udp_socket.set_broadcast(true)?;
        udp_socket.set_read_timeout(Some(Duration::from_millis(100)))?;
        
        // Store the socket in the existing Arc<Mutex>
        *self.socket.lock().unwrap() = Some(udp_socket);
        let socket = self.socket.clone();
        
        let (shutdown_tx, mut shutdown_rx) = broadcast::channel::<()>(1);
        self.shutdown_tx.lock().unwrap().replace(shutdown_tx);
        
        // Start listener task - move socket and handler into the task
        let listener_socket = socket.clone();
        let known_peers = self.known_peers.clone();
        let config = self.config.clone();
        let message_handler = self.message_handler.clone();
        
        tokio::spawn(async move {
            let mut buf = [0u8; 2048];
            loop {
                tokio::select! {
                    _ = shutdown_rx.recv() => break,
                    _ = tokio::time::sleep(Duration::from_millis(50)) => {
                        // Try to receive data without holding lock across await
                        let recv_result = {
                            let socket_guard = listener_socket.try_lock();
                            if let Ok(mut guard) = socket_guard {
                                if let Some(sock) = guard.as_mut() {
                                    sock.recv_from(&mut buf).ok()
                                } else {
                                    None
                                }
                            } else {
                                None
                            }
                        };
                        
                        if let Some((len, src)) = recv_result {
                            if let Ok(msg) = DiscoveryMessage::from_bytes(&buf[..len]) {
                                Self::handle_message_static(
                                    &msg, src, &listener_socket, &known_peers, &config, &message_handler
                                ).await;
                            }
                        }
                    }
                }
            }
        });
        
        // Start announcer task
        let announcer_socket = socket.clone();
        let config = self.config.clone();
        let _shutdown_tx2 = {
            let (tx, mut shutdown_rx2) = broadcast::channel::<()>(1);
            tokio::spawn(async move {
                let mut interval = tokio::time::interval(Duration::from_secs(10));
                loop {
                    tokio::select! {
                        _ = shutdown_rx2.recv() => break,
                        _ = interval.tick() => {
                            if let Err(e) = Self::announce_static(&announcer_socket, &config).await {
                                warn!("Announce failed: {}", e);
                            }
                        }
                    }
                }
            });
            tx
        };
        
        // Send initial announcement
        Self::announce_static(&socket, &self.config).await?;
        
        Ok(())
    }
    
    async fn handle_message_static(
        msg: &DiscoveryMessage,
        src: SocketAddr,
        listener_socket: &Arc<Mutex<Option<UdpSocket>>>,
        known_peers: &Arc<Mutex<HashMap<Uuid, PeerInfo>>>,
        config: &Arc<ConfigStore>,
        message_handler: &Arc<MessageHandler>,
    ) {
        let cfg = match config.load() {
            Ok(c) => c,
            Err(_) => return,
        };
        
        match msg {
            DiscoveryMessage::Discover { peer_id, peer_name: _, peer_type: _, api_port: _, ws_port: _, timestamp: _ } => {
                if *peer_id == cfg.self_peer.peer_id {
                    return;
                }
                let Some(house) = cfg.house else { return };
                // Respond with announce
                let announce = DiscoveryMessage::Announce {
                    house_id: house.house_id,
                    house_name: house.house_name.clone(),
                    peer_id: cfg.self_peer.peer_id,
                    peer_name: cfg.self_peer.peer_name.clone(),
                    peer_type: cfg.self_peer.peer_type,
                    api_port: cfg.self_peer.api_port,
                    ws_port: cfg.self_peer.ws_port,
                    member_count: cfg.known_peers.len() + 1,
                    timestamp: Utc::now(),
                };
                
                if let Ok(bytes) = announce.to_bytes() {
                    if let Ok(socket_guard) = listener_socket.try_lock() {
                        if let Some(sock) = socket_guard.as_ref() {
                            let _ = sock.send_to(&bytes, src);
                        }
                    }
                }
            }
            DiscoveryMessage::Announce { 
                house_id, 
                house_name, 
                peer_id, 
                peer_name, 
                peer_type, 
                api_port, 
                ws_port, 
                member_count: _,
                timestamp: _ 
            } => {
                if *peer_id == cfg.self_peer.peer_id {
                    return;
                }
                // If we already belong to a house, ignore announcements from other houses,
                // and evict any previously known peer that moved to a different house.
                if let Some(house) = &cfg.house {
                    if *house_id != house.house_id {
                        if cfg.known_peers.contains_key(peer_id) {
                            if let Ok(mut peers) = known_peers.lock() {
                                peers.remove(peer_id);
                            }
                            message_handler.handle_peer_left(*peer_id).await;
                        }
                        return;
                    }
                }
                
                let peer = PeerInfo {
                    peer_id: *peer_id,
                    peer_name: peer_name.clone(),
                    peer_type: *peer_type,
                    api_port: *api_port,
                    ws_port: *ws_port,
                    api_addr: src.ip(),
                    last_seen: Utc::now(),
                    house_id: *house_id,
                    house_name: house_name.clone(),
                };
                
                if let Ok(mut peers) = known_peers.lock() {
                    peers.insert(*peer_id, peer.clone());
                }
                
                if cfg.house.is_some() {
                    // Notify message handler - convert to protocol PeerInfo
                    let protocol_peer: ProtocolPeerInfo = peer.into();
                    message_handler.handle_peer_announced(protocol_peer, src.ip().to_string()).await;
                }
            }
            DiscoveryMessage::Heartbeat { house_id, peer_id, peer_name: _, timestamp: _ } => {
                let Some(house) = cfg.house else { return };
                if *house_id != house.house_id {
                    return;
                }
                if let Ok(mut peers) = known_peers.lock() {
                    if let Some(p) = peers.get_mut(peer_id) {
                        p.last_seen = Utc::now();
                    }
                }
            }
            DiscoveryMessage::Goodbye { house_id, peer_id, timestamp: _ } => {
                let Some(house) = cfg.house else { return };
                if *house_id != house.house_id {
                    return;
                }
                if let Ok(mut peers) = known_peers.lock() {
                    peers.remove(peer_id);
                }
                message_handler.handle_peer_left(*peer_id).await;
            }
        }
    }

    pub fn get_known_peers(&self) -> Vec<PeerInfo> {
        self.known_peers.lock().unwrap().values().cloned().collect()
    }
    
    pub async fn scan_wifi(&self) -> Result<storage::WifiInfo> {
        // Simplified - in real implementation would use Windows WiFi APIs
        Ok(storage::WifiInfo {
            ssid: "HomeNetwork".to_string(),
            bssid: "00:00:00:00:00:00".to_string(),
            signal_strength: -45,
        })
    }
    
    pub async fn discover_peers(&self, timeout_ms: u64) -> Result<Vec<PeerInfo>> {
        // Send DISCOVER message
        let config = self.config.load()?;
        let discover = DiscoveryMessage::Discover {
            peer_id: config.self_peer.peer_id,
            peer_name: config.self_peer.peer_name.clone(),
            peer_type: config.self_peer.peer_type,
            api_port: config.self_peer.api_port,
            ws_port: config.self_peer.ws_port,
            timestamp: Utc::now(),
        };
        
        let bytes = discover.to_bytes()?;
        
        // Broadcast to all interfaces
        if let Ok(socket_guard) = self.socket.lock() {
            if let Some(sock) = socket_guard.as_ref() {
                let broadcast_addr: SocketAddr = (DISCOVERY_BROADCAST_ADDR, DISCOVERY_PORT)
                    .to_socket_addrs()?.next().unwrap();
                let _ = sock.send_to(&bytes, broadcast_addr);
            }
        }
        
        // Wait for responses
        tokio::time::sleep(Duration::from_millis(timeout_ms)).await;
        
        let peers = self.known_peers.lock().unwrap();
        Ok(peers.values().cloned().collect())
    }
    
    pub async fn announce(&self) -> Result<()> {
        Self::announce_static(&self.socket, &self.config).await
    }

    pub async fn send_goodbye(&self) -> Result<()> {
        let cfg = self.config.load()?;
        let Some(house) = cfg.house else { return Ok(()) };
        let goodbye = DiscoveryMessage::Goodbye {
            house_id: house.house_id,
            peer_id: cfg.self_peer.peer_id,
            timestamp: Utc::now(),
        };
        let bytes = goodbye.to_bytes()?;
        if let Ok(socket_guard) = self.socket.lock() {
            if let Some(sock) = socket_guard.as_ref() {
                if let Ok(Some(broadcast_addr)) = (DISCOVERY_BROADCAST_ADDR, DISCOVERY_PORT)
                    .to_socket_addrs()
                    .map(|mut it| it.next())
                {
                    let _ = sock.send_to(&bytes, broadcast_addr);
                }
                if let Ok(IpAddr::V4(ipv4)) = local_ip_address::local_ip() {
                    let subnet_broadcast = Ipv4Addr::new(
                        ipv4.octets()[0],
                        ipv4.octets()[1],
                        ipv4.octets()[2],
                        255,
                    );
                    let subnet_addr: SocketAddr = (subnet_broadcast, DISCOVERY_PORT).into();
                    let _ = sock.send_to(&bytes, subnet_addr);
                }
            }
        }
        Ok(())
    }
    
    async fn announce_static(socket: &Arc<Mutex<Option<UdpSocket>>>, config: &Arc<ConfigStore>) -> Result<()> {
        let cfg = config.load()?;
        if let Some(house) = cfg.house {
            let announce = DiscoveryMessage::Announce {
                house_id: house.house_id,
                house_name: house.house_name,
                peer_id: cfg.self_peer.peer_id,
                peer_name: cfg.self_peer.peer_name,
                peer_type: cfg.self_peer.peer_type,
                api_port: cfg.self_peer.api_port,
                ws_port: cfg.self_peer.ws_port,
                member_count: cfg.known_peers.len() + 1,
                timestamp: Utc::now(),
            };
            
            let bytes = announce.to_bytes()?;
            
            if let Ok(socket_guard) = socket.lock() {
                if let Some(sock) = socket_guard.as_ref() {
                    let broadcast_addr: SocketAddr = (DISCOVERY_BROADCAST_ADDR, DISCOVERY_PORT)
                        .to_socket_addrs()?.next().unwrap();
                    sock.send_to(&bytes, broadcast_addr)?;
                    
                    // Also send to subnet broadcast
                    if let Ok(local_ip) = local_ip_address::local_ip() {
                        if let IpAddr::V4(ipv4) = local_ip {
                            let subnet_broadcast = Ipv4Addr::new(
                                ipv4.octets()[0],
                                ipv4.octets()[1],
                                ipv4.octets()[2],
                                255,
                            );
                            let subnet_addr: SocketAddr = (subnet_broadcast, DISCOVERY_PORT).into();
                            let _ = sock.send_to(&bytes, subnet_addr);
                        }
                    }
                }
            }
        }
        Ok(())
    }
}
