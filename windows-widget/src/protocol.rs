use serde::{Deserialize, Serialize, de::Error as SerdeError};
use std::collections::HashMap;
use uuid::Uuid;
use chrono::{DateTime, Utc};

// ============================================================================
// Discovery Protocol Types
// ============================================================================

pub const DISCOVERY_PORT: u16 = 54321;
pub const DISCOVERY_BROADCAST_ADDR: &str = "255.255.255.255";
pub const PROTOCOL_VERSION: u32 = 1;

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(tag = "type", rename_all = "UPPERCASE")]
pub enum DiscoveryMessage {
    Discover {
        peer_id: Uuid,
        peer_name: String,
        peer_type: PeerType,
        api_port: u16,
        ws_port: u16,
        timestamp: DateTime<Utc>,
    },
    Announce {
        house_id: Uuid,
        house_name: String,
        peer_id: Uuid,
        peer_name: String,
        peer_type: PeerType,
        api_port: u16,
        ws_port: u16,
        member_count: usize,
        #[serde(default)]
        owner_peer_id: Option<Uuid>,
        #[serde(default)]
        admin_peer_ids: Vec<Uuid>,
        timestamp: DateTime<Utc>,
    },
    Heartbeat {
        house_id: Uuid,
        peer_id: Uuid,
        peer_name: String,
        timestamp: DateTime<Utc>,
    },
    Goodbye {
        house_id: Uuid,
        peer_id: Uuid,
        timestamp: DateTime<Utc>,
    },
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq, Hash)]
#[serde(rename_all = "lowercase")]
pub enum PeerType {
    Windows,
    Android,
    Unknown,
}

impl Default for PeerType {
    fn default() -> Self {
        PeerType::Unknown
    }
}

impl DiscoveryMessage {
    pub fn house_id(&self) -> Option<Uuid> {
        match self {
            DiscoveryMessage::Announce { house_id, .. }
            | DiscoveryMessage::Heartbeat { house_id, .. }
            | DiscoveryMessage::Goodbye { house_id, .. } => Some(*house_id),
            DiscoveryMessage::Discover { .. } => None,
        }
    }

    pub fn peer_id(&self) -> Uuid {
        match self {
            DiscoveryMessage::Discover { peer_id, .. }
            | DiscoveryMessage::Announce { peer_id, .. }
            | DiscoveryMessage::Heartbeat { peer_id, .. }
            | DiscoveryMessage::Goodbye { peer_id, .. } => *peer_id,
        }
    }

    pub fn peer_name(&self) -> &str {
        match self {
            DiscoveryMessage::Discover { peer_name, .. }
            | DiscoveryMessage::Announce { peer_name, .. }
            | DiscoveryMessage::Heartbeat { peer_name, .. } => peer_name,
            DiscoveryMessage::Goodbye { .. } => "",
        }
    }

    pub fn to_json(&self) -> Result<String, serde_json::Error> {
        serde_json::to_string(self)
    }

    pub fn from_json(json: &str) -> Result<Self, serde_json::Error> {
        serde_json::from_str(json)
    }

    pub fn to_bytes(&self) -> Result<Vec<u8>, serde_json::Error> {
        self.to_json().map(|s| s.into_bytes())
    }

    pub fn from_bytes(bytes: &[u8]) -> Result<Self, serde_json::Error> {
        Self::from_json(std::str::from_utf8(bytes).map_err(|_| SerdeError::custom("invalid UTF-8"))?)
    }
}

// ============================================================================
// Messaging Protocol Types (HTTP + WebSocket)
// ============================================================================

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HandshakeRequest {
    pub house_id: Uuid,
    pub peer_id: Uuid,
    pub peer_name: String,
    pub peer_type: PeerType,
    pub pin_hash: String, // PBKDF2 derived
    pub timestamp: DateTime<Utc>,
    pub nonce: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HandshakeResponse {
    pub success: bool,
    pub session_token: Option<String>,
    pub house_name: Option<String>,
    #[serde(default)]
    pub owner_peer_id: Option<Uuid>,
    #[serde(default)]
    pub admin_peer_ids: Vec<Uuid>,
    pub members: Vec<PeerInfo>,
    pub custom_alerts: HashMap<String, CustomAlert>,
    pub error: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PeerInfo {
    pub peer_id: Uuid,
    pub peer_name: String,
    pub peer_type: PeerType,
    pub api_port: u16,
    pub ws_port: u16,
    pub last_seen: DateTime<Utc>,
    pub is_online: bool,
    pub is_self: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CustomAlert {
    pub id: String,
    pub name: String,
    pub audio_data: Vec<u8>, // Base64 encoded in transport
    pub format: AudioFormat,
    pub created_at: DateTime<Utc>,
    pub created_by: Uuid,
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "lowercase")]
pub enum AudioFormat {
    Opus,
    Wav,
    Mp3,
    Ogg,
}

// WebSocket Message Types
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum WsMessage {
    // Presence
    PeerJoined { peer: PeerInfo },
    PeerLeft { peer_id: Uuid },
    PeerUpdated { peer: PeerInfo },

    // Audio Alerts
    Alert {
        alert_id: String,
        alert_name: String,
        audio_data: Vec<u8>,
        format: AudioFormat,
        sender_id: Uuid,
        sender_name: String,
        #[serde(default)]
        house_id: Option<Uuid>,
        #[serde(default)]
        urgent: bool,
        #[serde(default)]
        duration_ms: u32,
        timestamp: DateTime<Utc>,
        nonce: String,
    },
    VoiceClip {
        clip_id: String,
        audio_data: Vec<u8>,
        format: AudioFormat,
        duration_ms: u32,
        sender_id: Uuid,
        sender_name: String,
        #[serde(default)]
        house_id: Option<Uuid>,
        timestamp: DateTime<Utc>,
        nonce: String,
    },

    // Control
    Ping { timestamp: DateTime<Utc> },
    Pong { timestamp: DateTime<Utc> },
    Ack { message_id: String },

    // Settings sync
    SettingsUpdated { key: String, value: serde_json::Value },

    // House governance / rename / PIN sync
    HouseSync {
        house_id: Uuid,
        house_name: String,
        owner_peer_id: Uuid,
        #[serde(default)]
        admin_peer_ids: Vec<Uuid>,
        #[serde(default)]
        pin_hash: Option<String>,
        #[serde(default)]
        plain_pin: Option<String>,
        sender_id: Uuid,
        timestamp: DateTime<Utc>,
    },
}

impl WsMessage {
    pub fn message_type(&self) -> &'static str {
        match self {
            WsMessage::PeerJoined { .. } => "peer_joined",
            WsMessage::PeerLeft { .. } => "peer_left",
            WsMessage::PeerUpdated { .. } => "peer_updated",
            WsMessage::Alert { .. } => "alert",
            WsMessage::VoiceClip { .. } => "voice_clip",
            WsMessage::Ping { .. } => "ping",
            WsMessage::Pong { .. } => "pong",
            WsMessage::Ack { .. } => "ack",
            WsMessage::SettingsUpdated { .. } => "settings_updated",
            WsMessage::HouseSync { .. } => "house_sync",
        }
    }

    pub fn to_json(&self) -> Result<String, serde_json::Error> {
        serde_json::to_string(self)
    }

    pub fn from_json(json: &str) -> Result<Self, serde_json::Error> {
        serde_json::from_str(json)
    }
}

// ============================================================================
// Audio Types
// ============================================================================

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AudioConfig {
    pub sample_rate: u32,
    pub channels: u16,
    pub bitrate: u32,
    pub frame_size: usize,
}

impl Default for AudioConfig {
    fn default() -> Self {
        Self {
            sample_rate: 48000,
            channels: 1,
            bitrate: 24000,
            frame_size: 960, // 20ms at 48kHz
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AudioChunk {
    pub data: Vec<u8>,
    pub sequence: u32,
    pub timestamp: DateTime<Utc>,
    pub is_final: bool,
}

// ============================================================================
// Configuration Types
// ============================================================================

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "lowercase")]
pub enum HouseRole {
    Owner,
    Admin,
    Member,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HouseConfig {
    pub house_id: Uuid,
    pub house_name: String,
    pub pin_hash: String,
    pub pin_salt: Vec<u8>,
    #[serde(default)]
    pub owner_peer_id: Option<Uuid>,
    #[serde(default)]
    pub admin_peer_ids: Vec<Uuid>,
    pub created_at: DateTime<Utc>,
    pub updated_at: DateTime<Utc>,
}

impl HouseConfig {
    pub fn role_for(&self, peer_id: &Uuid) -> HouseRole {
        match self.owner_peer_id {
            None => HouseRole::Owner, // Legacy house backward-compat
            Some(owner) if owner == *peer_id => HouseRole::Owner,
            Some(_) if self.admin_peer_ids.contains(peer_id) => HouseRole::Admin,
            _ => HouseRole::Member,
        }
    }

    pub fn can_edit(&self, peer_id: &Uuid) -> bool {
        matches!(self.role_for(peer_id), HouseRole::Owner | HouseRole::Admin)
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SavedHouseProfile {
    pub house: HouseConfig,
    #[serde(default)]
    pub plain_pin: String,
    #[serde(default)]
    pub known_peers: HashMap<Uuid, PeerConfig>,
    #[serde(default)]
    pub custom_alerts: HashMap<String, CustomAlert>,
    pub last_used_at: DateTime<Utc>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PeerConfig {
    pub peer_id: Uuid,
    pub peer_name: String,
    pub peer_type: PeerType,
    pub api_port: u16,
    pub ws_port: u16,
    pub api_addr: String, // IP address
    pub last_seen: DateTime<Utc>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AppConfig {
    pub house: Option<HouseConfig>,
    pub self_peer: PeerConfig,
    pub known_peers: HashMap<Uuid, PeerConfig>,
    pub custom_alerts: HashMap<String, CustomAlert>,
    pub settings: UserSettings,
    #[serde(default)]
    pub saved_houses: Vec<SavedHouseProfile>,
    #[serde(default)]
    pub peer_ding_counts: HashMap<Uuid, u32>,
}

fn default_glass_blur() -> u32 { 20 }
fn default_glass_darkness() -> f32 { 0.58 }
fn default_accent_color() -> String { "blue".to_string() }
fn default_card_density() -> String { "comfort".to_string() }
fn default_glass_style() -> String { "frosted".to_string() }

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct UserSettings {
    pub volume: f32, // 0.0 - 1.0
    pub auto_play: bool,
    pub show_notifications: bool,
    pub startup_minimized: bool,
    pub theme: Theme,
    pub language: String,
    #[serde(default = "default_glass_blur")]
    pub glass_blur: u32, // 0 - 40 px
    #[serde(default = "default_glass_darkness")]
    pub glass_darkness: f32, // 0.15 - 0.92
    #[serde(default = "default_accent_color")]
    pub accent_color: String, // "blue" | "emerald" | "amber" | "violet"
    #[serde(default = "default_card_density")]
    pub card_density: String, // "compact" | "comfort"
    #[serde(default = "default_glass_style")]
    pub glass_style: String, // "frosted" | "clear_glow"
    #[serde(default)]
    pub always_on_top: bool,
    #[serde(default)]
    pub muted: bool,
    #[serde(default)]
    pub pinned_quick_peer_id: Option<Uuid>,
    #[serde(default)]
    pub tutorial_completed: bool,
}

impl Default for UserSettings {
    fn default() -> Self {
        Self {
            volume: 0.8,
            auto_play: true,
            show_notifications: true,
            startup_minimized: false,
            theme: Theme::System,
            language: "en".to_string(),
            glass_blur: default_glass_blur(),
            glass_darkness: default_glass_darkness(),
            accent_color: default_accent_color(),
            card_density: default_card_density(),
            glass_style: default_glass_style(),
            always_on_top: false,
            muted: false,
            pinned_quick_peer_id: None,
            tutorial_completed: false,
        }
    }
}

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "lowercase")]
pub enum Theme {
    Light,
    Dark,
    System,
}

impl Default for AppConfig {
    fn default() -> Self {
        let peer_id = Uuid::new_v4();
        let local_ip = local_ip_address::local_ip().unwrap_or(std::net::IpAddr::V4(std::net::Ipv4Addr::new(127, 0, 0, 1)));
        
        Self {
            house: None,
            self_peer: PeerConfig {
                peer_id,
                peer_name: format!("Device-{}", &peer_id.to_string()[..8]),
                peer_type: PeerType::Windows,
                api_port: 8080,
                ws_port: 8081,
                api_addr: local_ip.to_string(),
                last_seen: Utc::now(),
            },
            known_peers: HashMap::new(),
            custom_alerts: HashMap::new(),
            settings: UserSettings::default(),
            saved_houses: Vec::new(),
            peer_ding_counts: HashMap::new(),
        }
    }
}

// ============================================================================
// Crypto Utilities
// ============================================================================

pub const PBKDF2_ITERATIONS: u32 = 100_000;
pub const KEY_LENGTH: usize = 32; // 256 bits
pub const SALT_LENGTH: usize = 16;

pub fn derive_pin_key(pin: &str, house_id: &Uuid, salt: &[u8]) -> Result<Vec<u8>, anyhow::Error> {
    use pbkdf2::pbkdf2_hmac;
    use sha2::Sha256;
    
    let mut key = vec![0u8; KEY_LENGTH];
    let password = format!("{}:{}", pin, house_id);
    pbkdf2_hmac::<Sha256>(password.as_bytes(), salt, PBKDF2_ITERATIONS, &mut key);
    Ok(key)
}

pub fn generate_salt() -> Vec<u8> {
    use rand::RngCore;
    let mut salt = vec![0u8; SALT_LENGTH];
    rand::thread_rng().fill_bytes(&mut salt);
    salt
}

pub fn hash_pin(pin: &str, house_id: &Uuid, salt: &[u8]) -> String {
    let key = derive_pin_key(pin, house_id, salt).expect("PBKDF2 failed");
    hex::encode(key)
}

pub fn verify_pin(pin: &str, house_id: &Uuid, salt: &[u8], expected_hash: &str) -> bool {
    let computed = hash_pin(pin, house_id, salt);
    use subtle::ConstantTimeEq;
    computed.as_bytes().ct_eq(expected_hash.as_bytes()).into()
}

pub fn generate_session_token() -> String {
    use rand::RngCore;
    let mut bytes = [0u8; 32];
    rand::thread_rng().fill_bytes(&mut bytes);
    hex::encode(bytes)
}

pub fn sign_message(message: &[u8], key: &[u8]) -> Vec<u8> {
    use hmac::{Hmac, Mac};
    use sha2::Sha256;
    
    let mut mac = Hmac::<Sha256>::new_from_slice(key).expect("HMAC key invalid");
    mac.update(message);
    mac.finalize().into_bytes().to_vec()
}

pub fn verify_signature(message: &[u8], key: &[u8], signature: &[u8]) -> bool {
    let expected = sign_message(message, key);
    use subtle::ConstantTimeEq;
    expected.as_slice().ct_eq(signature).into()
}
