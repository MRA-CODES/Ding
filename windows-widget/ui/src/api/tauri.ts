// Tauri API wrappers
import { invoke } from "@tauri-apps/api/core"
import { listen, emit } from "@tauri-apps/api/event"

// Config
export async function loadConfig() {
  return invoke<any>("load_config")
}

export async function saveConfig(config: any) {
  return invoke("save_config", { config })
}

// Window
export async function setWindowSize(width: number, height: number) {
  return invoke("set_window_size", { width, height })
}

export async function saveWindowSize(width: number, height: number) {
  return invoke("save_window_size", { width, height })
}

// Discovery
export async function scanWifi() {
  return invoke<any>("scan_wifi")
}

export async function discoverPeers(timeoutMs: number = 3000) {
  return invoke<any[]>("discover_peers", { timeoutMs })
}

export async function announceHouse() {
  return invoke("announce_house")
}

// House management
export async function createHouse(houseName: string, pin: string, deviceName: string) {
  return invoke<{ houseId: string; houseName: string }>("create_house", { houseName, pin, deviceName })
}

export async function joinHouse(pin: string, deviceName: string) {
  return invoke<{ houseId: string; houseName: string; peers: any[] }>("join_house", { pin, deviceName })
}

export async function changePin(newPin: string) {
  return invoke("change_pin", { newPin })
}

export async function updateSelfName(name: string) {
  return invoke("update_self_name", { name })
}

// Peer management
export async function renamePeer(peerId: string, name: string) {
  return invoke("rename_peer", { peerId, name })
}

// Audio
export async function startRecording(targetPeerId: string) {
  return invoke("start_recording", { targetPeerId })
}

export async function stopRecording(targetPeerId: string) {
  return invoke<string>("stop_recording", { targetPeerId })
}

export async function sendVoiceClip(targetPeerId: string, audioData: string) {
  return invoke("send_voice_clip", { targetPeerId, audioData })
}

export async function sendDefaultAlert(targetPeerId: string) {
  return invoke("send_default_alert", { targetPeerId })
}

export async function sendCustomAlert(targetPeerId: string, alertId: string) {
  return invoke("send_custom_alert", { targetPeerId, alertId })
}

export async function playAudio(audioData: string, volume: number) {
  return invoke("play_audio", { audioData, volume })
}

export async function playDefaultSound(volume: number) {
  return invoke("play_default_sound", { volume })
}

export async function setVolume(volume: number) {
  return invoke("set_volume", { volume })
}

// Custom alerts
export async function addCustomAlert(data: { peerId: string; name: string; audioData: string; format: string }) {
  return invoke<any>("add_custom_alert", data)
}

export async function deleteCustomAlert(alertId: string) {
  return invoke("delete_custom_alert", { alertId })
}

// History
export async function loadAlertHistory() {
  return invoke<any[]>("load_alert_history")
}

export async function saveAlertHistory(history: any[]) {
  return invoke("save_alert_history", { history })
}

// Events
export async function onPeerAnnounced(callback: (peer: any) => void) {
  return listen("peer-announced", (event) => callback(event.payload as any))
}

export async function onIncomingAlert(callback: (alert: any) => void) {
  return listen("incoming-alert", (event) => callback(event.payload as any))
}

export async function onPeerUpdate(callback: (peer: any) => void) {
  return listen("peer-update", (event) => callback(event.payload as any))
}

export async function onWindowResize(callback: (size: { width: number; height: number }) => void) {
  return listen("window-resize", (event) => callback(event.payload as { width: number; height: number }))
}

// Emit events to Rust
export function emitPeerAnnounced(peer: any) {
  emit("peer-announced", peer)
}

export function emitIncomingAlert(alert: any) {
  emit("incoming-alert", alert)
}

export function emitPeerUpdate(peer: any) {
  emit("peer-update", peer)
}

export function emitWindowResize(width: number, height: number) {
  emit("window-resize", { width, height })
}
