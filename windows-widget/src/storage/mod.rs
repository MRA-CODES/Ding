use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::{Arc, Mutex};
use std::fs;

use anyhow::Result;
use chrono::{DateTime, Utc};
use serde::{Deserialize, Serialize};
use tauri::{AppHandle, Manager};
use tracing::{debug, info, warn};
use uuid::Uuid;

// Re-export protocol types needed by the app
pub use crate::protocol::{AppConfig, CustomAlert, HouseConfig, PeerConfig, PeerType, Theme, UserSettings};

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct WifiInfo {
    pub ssid: String,
    pub bssid: String,
    pub signal_strength: i32,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HouseCreateResult {
    pub house_id: Uuid,
    pub house_name: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HouseJoinResult {
    pub house_id: Uuid,
    pub house_name: String,
    pub peers: Vec<crate::discovery::PeerInfo>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HistoryAlert {
    pub id: String,
    pub sender_id: String,
    pub sender_name: String,
    pub r#type: String, // "voice" | "sound"
    pub label: String,
    pub timestamp: String,
    pub audio_data: Option<String>,
}

pub struct ConfigStore {
    config_path: PathBuf,
    cache: Arc<Mutex<Option<AppConfig>>>,
}

impl ConfigStore {
    pub fn new(app_handle: &AppHandle) -> Result<Self> {
        let config_dir = app_handle
            .path()
            .app_config_dir()
            .map_err(|e| anyhow::anyhow!("Failed to get config dir: {}", e))?;
        
        fs::create_dir_all(&config_dir)?;
        
        let config_path = config_dir.join("config.json");
        
        Ok(Self {
            config_path,
            cache: Arc::new(Mutex::new(None)),
        })
    }
    
    pub fn load(&self) -> Result<AppConfig> {
        // Check cache first
        if let Some(cached) = self.cache.lock().unwrap().as_ref() {
            return Ok(cached.clone());
        }
        
        if self.config_path.exists() {
            let content = fs::read_to_string(&self.config_path)?;
            let config: AppConfig = serde_json::from_str(&content)?;
            self.cache.lock().unwrap().replace(config.clone());
            Ok(config)
        } else {
            let config = AppConfig::default();
            self.save(&config)?;
            Ok(config)
        }
    }
    
    pub fn save(&self, config: &AppConfig) -> Result<()> {
        let content = serde_json::to_string_pretty(config)?;
        fs::write(&self.config_path, content)?;
        self.cache.lock().unwrap().replace(config.clone());
        Ok(())
    }
    
    pub async fn create_house(
        &self,
        house_name: String,
        pin: String,
        device_name: String,
    ) -> Result<HouseCreateResult> {
        let mut config = self.load()?;
        
        let house_id = Uuid::new_v4();
        // Use house_id bytes (16-byte UUIDv4) as deterministic per-house salt so LAN peers
        // discovering house_id can derive the matching PBKDF2 key during /handshake.
        let salt = house_id.as_bytes().to_vec();
        let pin_hash = crate::protocol::hash_pin(&pin, &house_id, &salt);
        
        config.house = Some(HouseConfig {
            house_id,
            house_name: house_name.clone(),
            pin_hash,
            pin_salt: salt,
            created_at: Utc::now(),
            updated_at: Utc::now(),
        });
        
        config.self_peer.peer_name = device_name;
        config.self_peer.last_seen = Utc::now();
        
        self.save(&config)?;
        
        Ok(HouseCreateResult {
            house_id,
            house_name,
        })
    }

    pub async fn save_joined_house(
        &self,
        house_id: Uuid,
        house_name: String,
        pin: String,
        device_name: String,
        peers: Vec<crate::discovery::PeerInfo>,
    ) -> Result<HouseJoinResult> {
        let mut config = self.load()?;

        let salt = house_id.as_bytes().to_vec();
        let pin_hash = crate::protocol::hash_pin(&pin, &house_id, &salt);

        config.house = Some(HouseConfig {
            house_id,
            house_name: house_name.clone(),
            pin_hash,
            pin_salt: salt,
            created_at: Utc::now(),
            updated_at: Utc::now(),
        });

        config.self_peer.peer_name = device_name;
        config.self_peer.last_seen = Utc::now();

        for peer in &peers {
            if peer.peer_id != config.self_peer.peer_id {
                config.known_peers.insert(
                    peer.peer_id,
                    PeerConfig {
                        peer_id: peer.peer_id,
                        peer_name: peer.peer_name.clone(),
                        peer_type: peer.peer_type,
                        api_port: peer.api_port,
                        ws_port: peer.ws_port,
                        api_addr: peer.api_addr.to_string(),
                        last_seen: peer.last_seen,
                    },
                );
            }
        }

        self.save(&config)?;

        Ok(HouseJoinResult {
            house_id,
            house_name,
            peers,
        })
    }
    
    pub async fn join_house(
        &self,
        pin: String,
        device_name: String,
    ) -> Result<HouseJoinResult> {
        // In real implementation, this would handshake with the house owner
        // For now, simulate by loading existing config
        let mut config = self.load()?;
        
        if let Some(house) = &config.house {
            let salt = &house.pin_salt;
            let expected_hash = crate::protocol::hash_pin(&pin, &house.house_id, salt);
            if expected_hash != house.pin_hash {
                return Err(anyhow::anyhow!("Invalid PIN"));
            }
            
            config.self_peer.peer_name = device_name;
            config.self_peer.last_seen = Utc::now();
            self.save(&config)?;
            
            // Return mock peers for now
            Ok(HouseJoinResult {
                house_id: house.house_id,
                house_name: house.house_name.clone(),
                peers: vec![],
            })
        } else {
            Err(anyhow::anyhow!("No house found to join"))
        }
    }
    
    pub async fn change_pin(&self, new_pin: String) -> Result<()> {
        let mut config = self.load()?;
        if let Some(house) = &mut config.house {
            let salt = house.house_id.as_bytes().to_vec();
            house.pin_hash = crate::protocol::hash_pin(&new_pin, &house.house_id, &salt);
            house.pin_salt = salt;
            house.updated_at = Utc::now();
            self.save(&config)?;
        }
        Ok(())
    }
    
    pub async fn update_self_name(&self, name: String) -> Result<()> {
        let mut config = self.load()?;
        config.self_peer.peer_name = name;
        config.self_peer.last_seen = Utc::now();
        self.save(&config)?;
        Ok(())
    }
    
    pub async fn rename_peer(&self, peer_id: String, name: String) -> Result<()> {
        let mut config = self.load()?;
        let peer_uuid = Uuid::parse_str(&peer_id)?;
        if let Some(peer) = config.known_peers.get_mut(&peer_uuid) {
            peer.peer_name = name;
            self.save(&config)?;
        }
        Ok(())
    }

    pub async fn remove_peer(&self, peer_id: String) -> Result<()> {
        let mut config = self.load()?;
        let peer_uuid = Uuid::parse_str(&peer_id)?;
        if config.known_peers.remove(&peer_uuid).is_some() {
            self.save(&config)?;
        }
        Ok(())
    }

    pub async fn rename_house(&self, house_name: String) -> Result<()> {
        let trimmed = house_name.trim().to_string();
        if trimmed.is_empty() {
            return Err(anyhow::anyhow!("House name cannot be empty"));
        }
        let mut config = self.load()?;
        if let Some(house) = &mut config.house {
            house.house_name = trimmed;
            house.updated_at = Utc::now();
            self.save(&config)?;
        }
        Ok(())
    }

    pub async fn leave_house(&self) -> Result<()> {
        let mut config = self.load()?;
        config.house = None;
        config.known_peers.clear();
        self.save(&config)?;
        let history_path = self.config_path.with_file_name("history.json");
        if history_path.exists() {
            let _ = fs::remove_file(history_path);
        }
        Ok(())
    }

    pub async fn update_behavior_settings(
        &self,
        auto_play: bool,
        show_notifications: bool,
        always_on_top: bool,
        muted: bool,
    ) -> Result<()> {
        let mut config = self.load()?;
        config.settings.auto_play = auto_play;
        config.settings.show_notifications = show_notifications;
        config.settings.always_on_top = always_on_top;
        config.settings.muted = muted;
        self.save(&config)?;
        Ok(())
    }
    
    pub async fn set_volume(&self, volume: f32) -> Result<()> {
        let mut config = self.load()?;
        config.settings.volume = volume.clamp(0.0, 1.0);
        self.save(&config)?;
        Ok(())
    }

    pub async fn update_appearance(
        &self,
        glass_blur: u32,
        glass_darkness: f32,
        accent_color: String,
        card_density: String,
    ) -> Result<()> {
        let mut config = self.load()?;
        config.settings.glass_blur = glass_blur.min(40);
        config.settings.glass_darkness = glass_darkness.clamp(0.15, 0.92);
        config.settings.accent_color = accent_color;
        config.settings.card_density = card_density;
        self.save(&config)?;
        Ok(())
    }
    
    pub async fn add_custom_alert(
        &self,
        peer_id: String,
        name: String,
        audio_data: String,
        format: String,
    ) -> Result<CustomAlert> {
        use base64::{engine::general_purpose, Engine as _};
        let mut config = self.load()?;
        let alert_id = Uuid::new_v4().to_string();
        let peer_uuid = Uuid::parse_str(&peer_id)?;
        let decoded_bytes = general_purpose::STANDARD
            .decode(audio_data.trim())
            .unwrap_or_else(|_| audio_data.into_bytes());
        
        let alert = CustomAlert {
            id: alert_id.clone(),
            name,
            audio_data: decoded_bytes,
            format: match format.as_str() {
                "opus" => crate::protocol::AudioFormat::Opus,
                "wav" => crate::protocol::AudioFormat::Wav,
                "mp3" => crate::protocol::AudioFormat::Mp3,
                "ogg" => crate::protocol::AudioFormat::Ogg,
                _ => crate::protocol::AudioFormat::Wav,
            },
            created_at: Utc::now(),
            created_by: peer_uuid,
        };
        
        config.custom_alerts.insert(alert_id.clone(), alert.clone());
        self.save(&config)?;
        
        Ok(alert)
    }
    
    pub async fn delete_custom_alert(&self, alert_id: String) -> Result<()> {
        let mut config = self.load()?;
        config.custom_alerts.remove(&alert_id);
        self.save(&config)?;
        Ok(())
    }
    
    pub fn load_alert_history(&self) -> Result<Vec<HistoryAlert>> {
        let history_path = self.config_path.with_file_name("history.json");
        if history_path.exists() {
            let content = fs::read_to_string(&history_path)?;
            let history: Vec<HistoryAlert> = serde_json::from_str(&content)?;
            Ok(history)
        } else {
            Ok(vec![])
        }
    }
    
    pub fn save_alert_history(&self, history: &[HistoryAlert]) -> Result<()> {
        let history_path = self.config_path.with_file_name("history.json");
        let content = serde_json::to_string_pretty(history)?;
        fs::write(history_path, content)?;
        Ok(())
    }
    
    pub fn load_window_size(&self) -> Result<(u32, u32)> {
        let window_path = self.config_path.with_file_name("window.json");
        if window_path.exists() {
            let content = fs::read_to_string(&window_path)?;
            #[derive(Deserialize)]
            struct WindowSize { width: u32, height: u32 }
            let size: WindowSize = serde_json::from_str(&content)?;
            Ok((size.width, size.height))
        } else {
            Ok((360, 480))
        }
    }
    
    pub fn save_window_size(&self, width: u32, height: u32) -> Result<()> {
        let window_path = self.config_path.with_file_name("window.json");
        #[derive(Serialize)]
        struct WindowSize { width: u32, height: u32 }
        let content = serde_json::to_string_pretty(&WindowSize { width, height })?;
        fs::write(window_path, content)?;
        Ok(())
    }
}
