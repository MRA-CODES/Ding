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
    #[serde(default)]
    pub owner_peer_id: Option<Uuid>,
    #[serde(default)]
    pub admin_peer_ids: Vec<Uuid>,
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
        udp_socket.set_nonblocking(true)?;
        
        // Store the socket in the existing Arc<Mutex>
        *self.socket.lock().unwrap() = Some(udp_socket);
        let socket = self.socket.clone();
        
        let (shutdown_tx, mut shutdown_rx) = broadcast::channel::<()>(1);
        self.shutdown_tx.lock().unwrap().replace(shutdown_tx);
        
        // Start listener task - drain all queued UDP datagrams per tick without holding lock across await
        let listener_socket = socket.clone();
        let known_peers = self.known_peers.clone();
        let config = self.config.clone();
        let message_handler = self.message_handler.clone();
        
        tokio::spawn(async move {
            let mut buf = [0u8; 4096];
            loop {
                tokio::select! {
                    _ = shutdown_rx.recv() => break,
                    _ = tokio::time::sleep(Duration::from_millis(40)) => {
                        let mut packets: Vec<(Vec<u8>, SocketAddr)> = Vec::new();
                        if let Ok(mut guard) = listener_socket.try_lock() {
                            if let Some(sock) = guard.as_mut() {
                                while let Ok((len, src)) = sock.recv_from(&mut buf) {
                                    packets.push((buf[..len].to_vec(), src));
                                }
                            }
                        }
                        for (raw, src) in packets {
                            if let Ok(msg) = DiscoveryMessage::from_bytes(&raw) {
                                Self::handle_message_static(
                                    &msg, src, &listener_socket, &known_peers, &config, &message_handler
                                ).await;
                            }
                        }
                    }
                }
            }
        });
        
        // Start fast 5s announcer, IP-change detector & stale-peer reaper
        let announcer_socket = socket.clone();
        let config = self.config.clone();
        let reaper_peers = self.known_peers.clone();
        let reaper_handler = self.message_handler.clone();
        let _shutdown_tx2 = {
            let (tx, mut shutdown_rx2) = broadcast::channel::<()>(1);
            tokio::spawn(async move {
                let mut prev_ips = Self::current_ipv4_set();
                let mut interval = tokio::time::interval(Duration::from_secs(5));
                loop {
                    tokio::select! {
                        _ = shutdown_rx2.recv() => break,
                        _ = interval.tick() => {
                            let cur_ips = Self::current_ipv4_set();
                            if cur_ips != prev_ips {
                                prev_ips = cur_ips;
                                let _ = Self::broadcast_discover_static(&announcer_socket, &config).await;
                            }
                            // Reap stale peers offline after 18s without packet
                            let now = Utc::now();
                            let stale_ids: Vec<Uuid> = {
                                let mut guard = reaper_peers.lock().unwrap();
                                let expired: Vec<Uuid> = guard
                                    .iter()
                                    .filter(|(_, p)| now.signed_duration_since(p.last_seen).num_seconds() > 18)
                                    .map(|(id, _)| *id)
                                    .collect();
                                for id in &expired {
                                    guard.remove(id);
                                }
                                expired
                            };
                            for id in stale_ids {
                                reaper_handler.handle_peer_offline(id).await;
                            }
                            if let Err(e) = Self::announce_static(&announcer_socket, &config).await {
                                warn!("Announce failed: {}", e);
                            }
                        }
                    }
                }
            });
            tx
        };
        
        // Initial burst on startup so peers discover us immediately
        self.trigger_presence_burst().await;
        
        Ok(())
    }

    pub async fn trigger_presence_burst(&self) {
        for i in 0..3 {
            let _ = Self::announce_static(&self.socket, &self.config).await;
            let _ = Self::broadcast_discover_static(&self.socket, &self.config).await;
            if i < 2 {
                tokio::time::sleep(Duration::from_millis(250)).await;
            }
        }
    }

    fn current_ipv4_set() -> Vec<Ipv4Addr> {
        let mut out = Vec::new();
        if let Ok(ifaces) = local_ip_address::list_afinet_netifas() {
            for (_name, ip) in ifaces {
                if let IpAddr::V4(v4) = ip {
                    if !v4.is_loopback() && !v4.is_unspecified() && !out.contains(&v4) {
                        out.push(v4);
                    }
                }
            }
        }
        out.sort();
        out
    }

    fn broadcast_targets() -> Vec<SocketAddr> {
        let mut addrs = Vec::new();
        if let Ok(Some(global)) = (DISCOVERY_BROADCAST_ADDR, DISCOVERY_PORT)
            .to_socket_addrs()
            .map(|mut it| it.next())
        {
            addrs.push(global);
        }
        for v4 in Self::current_ipv4_set() {
            let octets = v4.octets();
            let sub = Ipv4Addr::new(octets[0], octets[1], octets[2], 255);
            let sa: SocketAddr = (sub, DISCOVERY_PORT).into();
            if !addrs.contains(&sa) {
                addrs.push(sa);
            }
        }
        addrs
    }

    async fn broadcast_discover_static(
        socket: &Arc<Mutex<Option<UdpSocket>>>,
        config: &Arc<ConfigStore>,
    ) -> Result<()> {
        let cfg = config.load()?;
        let discover = DiscoveryMessage::Discover {
            peer_id: cfg.self_peer.peer_id,
            peer_name: cfg.self_peer.peer_name,
            peer_type: cfg.self_peer.peer_type,
            api_port: cfg.self_peer.api_port,
            ws_port: cfg.self_peer.ws_port,
            timestamp: Utc::now(),
        };
        let bytes = discover.to_bytes()?;
        if let Ok(socket_guard) = socket.lock() {
            if let Some(sock) = socket_guard.as_ref() {
                for target in Self::broadcast_targets() {
                    let _ = sock.send_to(&bytes, target);
                }
            }
        }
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
                    owner_peer_id: house.owner_peer_id,
                    admin_peer_ids: house.admin_peer_ids.clone(),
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
                owner_peer_id,
                admin_peer_ids,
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
                    owner_peer_id: *owner_peer_id,
                    admin_peer_ids: admin_peer_ids.clone(),
                };

                let was_online = {
                    let mut peers = known_peers.lock().unwrap();
                    let prev = peers.get(peer_id).map(|p| p.api_addr == src.ip() && p.house_name == *house_name);
                    peers.insert(*peer_id, peer.clone());
                    prev.unwrap_or(false)
                };
                
                if let Some(house) = &cfg.house {
                    // Sync house metadata if announced by an authorized peer
                    let from_auth = owner_peer_id.map_or(false, |owner| {
                        *peer_id == owner || admin_peer_ids.contains(peer_id)
                    });
                    if from_auth
                        && (house.house_name != *house_name
                            || (house.owner_peer_id.is_none() && owner_peer_id.is_some())
                            || house.admin_peer_ids != *admin_peer_ids)
                    {
                        let sync_msg = crate::protocol::WsMessage::HouseSync {
                            house_id: *house_id,
                            house_name: house_name.clone(),
                            owner_peer_id: owner_peer_id.unwrap_or(*peer_id),
                            admin_peer_ids: admin_peer_ids.clone(),
                            pin_hash: None,
                            plain_pin: None,
                            sender_id: *peer_id,
                            timestamp: Utc::now(),
                        };
                        let _ = config.apply_remote_house_sync(&sync_msg).await;
                    }

                    if !was_online || cfg.known_peers.get(peer_id).map(|k| k.api_addr != src.ip().to_string()).unwrap_or(true) {
                        let protocol_peer: ProtocolPeerInfo = peer.into();
                        message_handler.handle_peer_announced(protocol_peer, src.ip().to_string()).await;
                    }
                }
            }
            DiscoveryMessage::Heartbeat { house_id, peer_id, peer_name, timestamp: _ } => {
                let Some(house) = cfg.house else { return };
                if *house_id != house.house_id || *peer_id == cfg.self_peer.peer_id {
                    return;
                }
                let resurrected = {
                    let mut peers = known_peers.lock().unwrap();
                    if let Some(p) = peers.get_mut(peer_id) {
                        p.last_seen = Utc::now();
                        p.api_addr = src.ip();
                        None
                    } else {
                        let known = cfg.known_peers.get(peer_id);
                        let p = PeerInfo {
                            peer_id: *peer_id,
                            peer_name: known.map(|k| k.peer_name.clone()).unwrap_or_else(|| peer_name.clone()),
                            peer_type: known.map(|k| k.peer_type).unwrap_or(PeerType::Unknown),
                            api_port: known.map(|k| k.api_port).unwrap_or(8080),
                            ws_port: known.map(|k| k.ws_port).unwrap_or(8081),
                            api_addr: src.ip(),
                            last_seen: Utc::now(),
                            house_id: house.house_id,
                            house_name: house.house_name.clone(),
                            owner_peer_id: house.owner_peer_id,
                            admin_peer_ids: house.admin_peer_ids.clone(),
                        };
                        peers.insert(*peer_id, p.clone());
                        Some(p)
                    }
                };
                if let Some(p) = resurrected {
                    message_handler.handle_peer_announced(p.into(), src.ip().to_string()).await;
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
                for target in Self::broadcast_targets() {
                    let _ = sock.send_to(&bytes, target);
                }
            }
        }
        Ok(())
    }

    pub fn clear_discovered_peers(&self) {
        self.known_peers.lock().unwrap().clear();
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
                owner_peer_id: house.owner_peer_id,
                admin_peer_ids: house.admin_peer_ids,
                timestamp: Utc::now(),
            };
            
            let bytes = announce.to_bytes()?;
            
            if let Ok(socket_guard) = socket.lock() {
                if let Some(sock) = socket_guard.as_ref() {
                    for target in Self::broadcast_targets() {
                        let _ = sock.send_to(&bytes, target);
                    }
                }
            }
        }
        Ok(())
    }
}
