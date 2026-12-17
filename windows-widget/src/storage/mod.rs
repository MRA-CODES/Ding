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
pub use crate::protocol::{
    AppConfig, CustomAlert, HouseConfig, PeerConfig, PeerType, SavedHouseProfile, Theme,
    UserSettings, WsMessage,
};

pub const MAX_SAVED_HOUSES: usize = 3;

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
    
    fn merge_into_saved_houses(config: &AppConfig, plain_pin: &str) -> Vec<SavedHouseProfile> {
        let Some(active) = &config.house else {
            return config.saved_houses.iter().take(MAX_SAVED_HOUSES).cloned().collect();
        };
        let existing_pin = config
            .saved_houses
            .iter()
            .find(|s| s.house.house_id == active.house_id)
            .map(|s| s.plain_pin.as_str())
            .unwrap_or("");
        let resolved_pin = if !plain_pin.is_empty() {
            plain_pin.to_string()
        } else {
            existing_pin.to_string()
        };
        let entry = SavedHouseProfile {
            house: active.clone(),
            plain_pin: resolved_pin,
            known_peers: config.known_peers.clone(),
            custom_alerts: config.custom_alerts.clone(),
            last_used_at: Utc::now(),
        };
        let mut out = vec![entry];
        for s in &config.saved_houses {
            if s.house.house_id != active.house_id && out.len() < MAX_SAVED_HOUSES {
                out.push(s.clone());
            }
        }
        out
    }

    pub fn active_plain_pin(&self) -> String {
        self.load()
            .ok()
            .and_then(|c| {
                let hid = c.house.as_ref()?.house_id;
                c.saved_houses
                    .into_iter()
                    .find(|s| s.house.house_id == hid)
                    .map(|s| s.plain_pin)
            })
            .unwrap_or_default()
    }

    pub async fn create_house(
        &self,
        house_name: String,
        pin: String,
        device_name: String,
    ) -> Result<HouseCreateResult> {
        let mut config = self.load()?;
        let prev_pin = self.active_plain_pin();
        config.saved_houses = Self::merge_into_saved_houses(&config, &prev_pin);

        let house_id = Uuid::new_v4();
        let salt = house_id.as_bytes().to_vec();
        let pin_hash = crate::protocol::hash_pin(&pin, &house_id, &salt);
        let owner_id = config.self_peer.peer_id;

        config.house = Some(HouseConfig {
            house_id,
            house_name: house_name.clone(),
            pin_hash,
            pin_salt: salt,
            owner_peer_id: Some(owner_id),
            admin_peer_ids: vec![owner_id],
            created_at: Utc::now(),
            updated_at: Utc::now(),
        });

        config.self_peer.peer_name = device_name;
        config.self_peer.last_seen = Utc::now();
        config.known_peers.clear();
        config.settings.pinned_quick_peer_id = None;
        config.saved_houses = Self::merge_into_saved_houses(&config, &pin);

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
        owner_peer_id: Option<Uuid>,
        admin_peer_ids: Vec<Uuid>,
    ) -> Result<HouseJoinResult> {
        let mut config = self.load()?;
        let prev_pin = self.active_plain_pin();
        config.saved_houses = Self::merge_into_saved_houses(&config, &prev_pin);

        let existing_saved = config
            .saved_houses
            .iter()
            .find(|s| s.house.house_id == house_id)
            .cloned();

        let salt = house_id.as_bytes().to_vec();
        let pin_hash = crate::protocol::hash_pin(&pin, &house_id, &salt);

        let resolved_owner = owner_peer_id.or_else(|| existing_saved.as_ref().and_then(|s| s.house.owner_peer_id));
        let resolved_admins = if !admin_peer_ids.is_empty() {
            admin_peer_ids
        } else {
            existing_saved.as_ref().map(|s| s.house.admin_peer_ids.clone()).unwrap_or_default()
        };

        config.house = Some(HouseConfig {
            house_id,
            house_name: house_name.clone(),
            pin_hash,
            pin_salt: salt,
            owner_peer_id: resolved_owner,
            admin_peer_ids: resolved_admins,
            created_at: existing_saved.as_ref().map(|s| s.house.created_at).unwrap_or_else(Utc::now),
            updated_at: Utc::now(),
        });

        config.self_peer.peer_name = device_name;
        config.self_peer.last_seen = Utc::now();
        config.known_peers = existing_saved.map(|s| s.known_peers).unwrap_or_default();
        config.settings.pinned_quick_peer_id = None;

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

        config.saved_houses = Self::merge_into_saved_houses(&config, &pin);
        self.save(&config)?;

        Ok(HouseJoinResult {
            house_id,
            house_name,
            peers,
        })
    }

    pub async fn prepare_add_another_house(&self) -> Result<()> {
        let mut config = self.load()?;
        let prev_pin = self.active_plain_pin();
        config.saved_houses = Self::merge_into_saved_houses(&config, &prev_pin);
        config.house = None;
        config.known_peers.clear();
        config.settings.pinned_quick_peer_id = None;
        self.save(&config)?;
        Ok(())
    }

    pub async fn switch_house(&self, house_id: Uuid) -> Result<Option<(AppConfig, String)>> {
        let mut config = self.load()?;
        let prev_pin = self.active_plain_pin();
        let all_saved = Self::merge_into_saved_houses(&config, &prev_pin);
        let Some(target) = all_saved.iter().find(|s| s.house.house_id == house_id).cloned() else {
            return Ok(None);
        };
        config.house = Some(target.house.clone());
        config.known_peers = target.known_peers.clone();
        if !target.custom_alerts.is_empty() {
            config.custom_alerts = target.custom_alerts.clone();
        }
        config.settings.pinned_quick_peer_id = None;
        config.saved_houses = all_saved;
        config.saved_houses = Self::merge_into_saved_houses(&config, &target.plain_pin);
        self.save(&config)?;
        Ok(Some((config, target.plain_pin)))
    }

    pub async fn forget_saved_house(&self, house_id: Uuid) -> Result<AppConfig> {
        let mut config = self.load()?;
        let remaining: Vec<SavedHouseProfile> = config
            .saved_houses
            .into_iter()
            .filter(|s| s.house.house_id != house_id)
            .collect();
        config.saved_houses = remaining.clone();
        if config.house.as_ref().map(|h| h.house_id) == Some(house_id) {
            if let Some(next) = remaining.first().cloned() {
                config.house = Some(next.house);
                config.known_peers = next.known_peers;
                config.custom_alerts = next.custom_alerts;
            } else {
                config.house = None;
                config.known_peers.clear();
            }
            config.settings.pinned_quick_peer_id = None;
        }
        self.save(&config)?;
        Ok(config)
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
    
    pub async fn change_pin(&self, new_pin: String) -> Result<AppConfig> {
        let mut config = self.load()?;
        let self_id = config.self_peer.peer_id;
        let Some(house) = &mut config.house else {
            return Err(anyhow::anyhow!("No active house"));
        };
        if !house.can_edit(&self_id) {
            return Err(anyhow::anyhow!("Only the House Owner or Admins can change the PIN"));
        }
        let salt = house.house_id.as_bytes().to_vec();
        house.pin_hash = crate::protocol::hash_pin(&new_pin, &house.house_id, &salt);
        house.pin_salt = salt;
        house.updated_at = Utc::now();
        config.saved_houses = Self::merge_into_saved_houses(&config, &new_pin);
        self.save(&config)?;
        Ok(config)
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

    pub async fn rename_house(&self, house_name: String) -> Result<AppConfig> {
        let trimmed = house_name.trim().to_string();
        if trimmed.is_empty() {
            return Err(anyhow::anyhow!("House name cannot be empty"));
        }
        let mut config = self.load()?;
        let self_id = config.self_peer.peer_id;
        let Some(house) = &mut config.house else {
            return Err(anyhow::anyhow!("No active house"));
        };
        if !house.can_edit(&self_id) {
            return Err(anyhow::anyhow!("Only the House Owner or Admins can rename the house"));
        }
        house.house_name = trimmed;
        house.updated_at = Utc::now();
        let pin = self.active_plain_pin();
        config.saved_houses = Self::merge_into_saved_houses(&config, &pin);
        self.save(&config)?;
        Ok(config)
    }

    pub async fn toggle_peer_admin(&self, target_peer_id: Uuid) -> Result<AppConfig> {
        let mut config = self.load()?;
        let self_id = config.self_peer.peer_id;
        let Some(house) = &mut config.house else {
            return Err(anyhow::anyhow!("No active house"));
        };
        if house.owner_peer_id.is_some() && house.owner_peer_id != Some(self_id) {
            return Err(anyhow::anyhow!("Only the House Owner can manage admins"));
        }
        if target_peer_id == self_id || house.owner_peer_id == Some(target_peer_id) {
            return Ok(config);
        }
        if let Some(pos) = house.admin_peer_ids.iter().position(|id| *id == target_peer_id) {
            house.admin_peer_ids.remove(pos);
        } else {
            house.admin_peer_ids.push(target_peer_id);
        }
        house.updated_at = Utc::now();
        let pin = self.active_plain_pin();
        config.saved_houses = Self::merge_into_saved_houses(&config, &pin);
        self.save(&config)?;
        Ok(config)
    }

    pub async fn apply_remote_house_sync(&self, sync: &WsMessage) -> Result<Option<AppConfig>> {
        let WsMessage::HouseSync {
            house_id,
            house_name,
            owner_peer_id,
            admin_peer_ids,
            pin_hash,
            plain_pin,
            sender_id,
            ..
        } = sync
        else {
            return Ok(None);
        };

        let mut config = self.load()?;
        let Some(house) = &mut config.house else {
            return Ok(None);
        };
        if house.house_id != *house_id {
            return Ok(None);
        }

        let allowed = house.owner_peer_id.is_none()
            || house.owner_peer_id == Some(*sender_id)
            || house.admin_peer_ids.contains(sender_id)
            || *sender_id == *owner_peer_id;
        if !allowed {
            return Ok(None);
        }

        if !house_name.trim().is_empty() {
            house.house_name = house_name.trim().to_string();
        }
        house.owner_peer_id = Some(*owner_peer_id);
        house.admin_peer_ids = admin_peer_ids.clone();
        if let Some(ph) = pin_hash {
            house.pin_hash = ph.clone();
        }
        house.updated_at = Utc::now();

        let next_pin = plain_pin
            .as_ref()
            .filter(|p| p.len() == 4)
            .cloned()
            .unwrap_or_else(|| self.active_plain_pin());
        config.saved_houses = Self::merge_into_saved_houses(&config, &next_pin);
        self.save(&config)?;
        Ok(Some(config))
    }

    pub async fn set_pinned_quick_peer(&self, peer_id: Option<Uuid>) -> Result<()> {
        let mut config = self.load()?;
        config.settings.pinned_quick_peer_id = peer_id;
        self.save(&config)?;
        Ok(())
    }

    pub async fn increment_peer_ding_count(&self, peer_id: Uuid) -> Result<()> {
        let mut config = self.load()?;
        if peer_id == config.self_peer.peer_id {
            return Ok(());
        }
        *config.peer_ding_counts.entry(peer_id).or_insert(0) += 1;
        self.save(&config)?;
        Ok(())
    }

    pub async fn set_tutorial_completed(&self, completed: bool) -> Result<()> {
        let mut config = self.load()?;
        config.settings.tutorial_completed = completed;
        self.save(&config)?;
        Ok(())
    }

    pub fn resolve_quick_target_peer_id(config: &AppConfig, candidates: &[Uuid]) -> Option<Uuid> {
        let others: Vec<Uuid> = candidates
            .iter()
            .copied()
            .filter(|id| *id != config.self_peer.peer_id)
            .collect();
        if others.is_empty() {
            return None;
        }
        if let Some(pinned) = config.settings.pinned_quick_peer_id {
            return others.iter().copied().find(|id| *id == pinned).or(Some(pinned));
        }
        // Only if never set: return the most-dinged recipient
        others
            .iter()
            .copied()
            .max_by_key(|id| config.peer_ding_counts.get(id).copied().unwrap_or(0))
            .or_else(|| others.first().copied())
    }

    pub async fn leave_house(&self) -> Result<()> {
        let mut config = self.load()?;
        if let Some(active) = &config.house {
            let active_id = active.house_id;
            config.saved_houses.retain(|s| s.house.house_id != active_id);
        }
        config.house = None;
        config.known_peers.clear();
        config.settings.pinned_quick_peer_id = None;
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
        glass_style: Option<String>,
    ) -> Result<()> {
        let mut config = self.load()?;
        config.settings.glass_blur = glass_blur.min(40);
        config.settings.glass_darkness = glass_darkness.clamp(0.15, 0.92);
        config.settings.accent_color = accent_color;
        config.settings.card_density = card_density;
        if let Some(style) = glass_style {
            config.settings.glass_style = if style == "clear_glow" {
                "clear_glow".to_string()
            } else {
                "frosted".to_string()
            };
        }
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
        let compact: Vec<HistoryAlert> = history
            .iter()
            .take(20)
            .enumerate()
            .map(|(idx, h)| {
                if idx >= 10 && h.audio_data.is_some() {
                    let mut cloned = h.clone();
                    cloned.audio_data = None;
                    cloned
                } else {
                    h.clone()
                }
            })
            .collect();
        let content = serde_json::to_string_pretty(&compact)?;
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
