import { defineStore } from "pinia"
import { ref, computed } from "vue"
import { invoke } from "@tauri-apps/api/core"
import { listen } from "@tauri-apps/api/event"

export type AccentColorId = "blue" | "emerald" | "amber" | "violet"

export const ACCENT_PALETTE: Record<AccentColorId, {
  primary: string
  light: string
  deep: string
  glow: string
}> = {
  blue: {
    primary: "#0a84ff",
    light: "#47a6ff",
    deep: "#0062d1",
    glow: "rgba(10, 132, 255, 0.36)"
  },
  emerald: {
    primary: "#30d158",
    light: "#5ae37d",
    deep: "#1ea342",
    glow: "rgba(48, 209, 88, 0.34)"
  },
  amber: {
    primary: "#ff9f0a",
    light: "#ffbc4d",
    deep: "#d97706",
    glow: "rgba(255, 159, 10, 0.34)"
  },
  violet: {
    primary: "#bf5af2",
    light: "#d688ff",
    deep: "#9333ea",
    glow: "rgba(191, 90, 242, 0.36)"
  }
}

export interface Peer {
  peerId: string
  peerName: string
  peerType: "windows" | "android" | "unknown"
  isOnline: boolean
  apiPort: number
  wsPort: number
  lastSeen: string
}

export interface CustomAlert {
  id: string
  name: string
  audioData: string
  format: string
  createdAt: string
  createdBy: string
}

export interface HistoryAlert {
  id: string
  senderId: string
  senderName: string
  type: "voice" | "sound"
  label: string
  timestamp: string
  audioData?: string
}

function normalizePeer(raw: any, forceOnline = false): Peer {
  return {
    peerId: raw.peerId ?? raw.peer_id ?? "",
    peerName: raw.peerName ?? raw.peer_name ?? "Unknown Device",
    peerType: ((raw.peerType ?? raw.peer_type ?? "unknown") as string).toLowerCase() as "windows" | "android" | "unknown",
    isOnline: forceOnline ? true : Boolean(raw.isOnline ?? raw.is_online ?? false),
    apiPort: raw.apiPort ?? raw.api_port ?? 8080,
    wsPort: raw.wsPort ?? raw.ws_port ?? 8081,
    lastSeen: raw.lastSeen ?? raw.last_seen ?? new Date().toISOString()
  }
}

function uint8ToBase64(bytes: number[]): string {
  let binary = ""
  const chunkSize = 0x8000
  for (let i = 0; i < bytes.length; i += chunkSize) {
    binary += String.fromCharCode(...bytes.slice(i, i + chunkSize))
  }
  return btoa(binary)
}

function normalizeCustomAlert(raw: any): CustomAlert {
  let audioData = raw.audioData ?? raw.audio_data ?? ""
  if (Array.isArray(audioData)) {
    audioData = uint8ToBase64(audioData)
  }
  return {
    id: raw.id ?? "",
    name: raw.name ?? "Custom Alert",
    audioData,
    format: (raw.format ?? "wav").toString().toLowerCase(),
    createdAt: raw.createdAt ?? raw.created_at ?? new Date().toISOString(),
    createdBy: raw.createdBy ?? raw.created_by ?? ""
  }
}

function normalizeHistoryAlert(raw: any): HistoryAlert {
  return {
    id: raw.id ?? crypto.randomUUID(),
    senderId: raw.senderId ?? raw.sender_id ?? "",
    senderName: raw.senderName ?? raw.sender_name ?? "Unknown",
    type: raw.type === "voice" ? "voice" : "sound",
    label: raw.label ?? "Alert",
    timestamp: raw.timestamp ?? new Date().toISOString(),
    audioData: raw.audioData ?? raw.audio_data ?? undefined
  }
}

function toRustHistoryAlert(alert: HistoryAlert) {
  return {
    id: alert.id,
    sender_id: alert.senderId,
    sender_name: alert.senderName,
    type: alert.type,
    label: alert.label,
    timestamp: alert.timestamp,
    audio_data: alert.audioData ?? null
  }
}

export const useHouseStore = defineStore("house", () => {
  // State
  const houseId = ref<string | null>(null)
  const houseName = ref("")
  const pin = ref("")
  const selfPeerId = ref("")
  const selfName = ref("")
  const peers = ref<Peer[]>([])
  const customAlerts = ref<Record<string, CustomAlert>>({})
  const alertHistory = ref<HistoryAlert[]>([])
  const recentAlerts = ref<HistoryAlert[]>([])
  const volume = ref(0.8)
  const autoPlay = ref(true)
  const showNotifications = ref(true)
  const alwaysOnTop = ref(false)
  const muted = ref(false)
  const launchOnStartup = ref(false)
  const firewallAllowed = ref(false)
  const exePath = ref("")
  const isDevBuild = ref(false)
  const glassBlur = ref(20)
  const glassDarkness = ref(0.58)
  const accentColor = ref<"blue" | "emerald" | "amber" | "violet">("blue")
  const cardDensity = ref<"compact" | "comfort">("comfort")
  const isRecording = ref<Record<string, boolean>>({})
  const recordingSeconds = ref<Record<string, number>>({})
  const loading = ref(false)
  const error = ref<string | null>(null)
  const toast = ref<{ message: string; kind: "info" | "error" } | null>(null)
  let toastTimer: ReturnType<typeof setTimeout> | null = null

  function showToast(message: string, kind: "info" | "error" = "info") {
    toast.value = { message, kind }
    if (toastTimer) clearTimeout(toastTimer)
    toastTimer = setTimeout(() => {
      toast.value = null
    }, 3200)
  }

  let discoveryListenerRegistered = false

  // Computed
  const isInHouse = computed(() => Boolean(houseId.value))
  const onlinePeers = computed(() => peers.value.filter(p => p.isOnline))
  const otherPeers = computed(() => peers.value.filter(p => p.peerId !== selfPeerId.value))

  function ensureSelfPeerInList(nameOverride?: string) {
    if (!selfPeerId.value) return
    const existing = peers.value.find(p => p.peerId === selfPeerId.value)
    if (existing) {
      if (nameOverride) existing.peerName = nameOverride
      existing.isOnline = true
    } else {
      peers.value.unshift({
        peerId: selfPeerId.value,
        peerName: nameOverride || selfName.value || "This PC",
        peerType: "windows",
        isOnline: true,
        apiPort: 8080,
        wsPort: 8081,
        lastSeen: new Date().toISOString()
      })
    }
  }

  // Initialize from stored config
  async function initialize() {
    loading.value = true
    error.value = null

    try {
      const config = await invoke<any>("load_config")
      const house = config.house
      const selfPeerRaw = config.selfPeer ?? config.self_peer
      const knownPeersRaw = config.knownPeers ?? config.known_peers ?? {}
      const customAlertsRaw = config.customAlerts ?? config.custom_alerts ?? {}
      const settingsRaw = config.settings ?? {}

      if (house) {
        houseId.value = house.houseId ?? house.house_id ?? null
        houseName.value = house.houseName ?? house.house_name ?? ""
      } else {
        houseId.value = null
        houseName.value = ""
      }

      if (selfPeerRaw) {
        selfPeerId.value = selfPeerRaw.peerId ?? selfPeerRaw.peer_id ?? ""
        selfName.value = selfPeerRaw.peerName ?? selfPeerRaw.peer_name ?? ""
      }

      volume.value = typeof settingsRaw.volume === "number" ? settingsRaw.volume : 0.8
      autoPlay.value = typeof (settingsRaw.autoPlay ?? settingsRaw.auto_play) === "boolean"
        ? Boolean(settingsRaw.autoPlay ?? settingsRaw.auto_play)
        : true
      showNotifications.value = typeof (settingsRaw.showNotifications ?? settingsRaw.show_notifications) === "boolean"
        ? Boolean(settingsRaw.showNotifications ?? settingsRaw.show_notifications)
        : true
      alwaysOnTop.value = Boolean(settingsRaw.alwaysOnTop ?? settingsRaw.always_on_top ?? false)
      muted.value = Boolean(settingsRaw.muted ?? false)
      const rawBlur = settingsRaw.glassBlur ?? settingsRaw.glass_blur
      const rawDarkness = settingsRaw.glassDarkness ?? settingsRaw.glass_darkness
      const rawAccent = settingsRaw.accentColor ?? settingsRaw.accent_color
      const rawDensity = settingsRaw.cardDensity ?? settingsRaw.card_density
      if (typeof rawBlur === "number") glassBlur.value = Math.max(0, Math.min(40, rawBlur))
      if (typeof rawDarkness === "number") glassDarkness.value = Math.max(0.15, Math.min(0.92, rawDarkness))
      if (rawAccent === "blue" || rawAccent === "emerald" || rawAccent === "amber" || rawAccent === "violet") {
        accentColor.value = rawAccent
      }
      if (rawDensity === "compact" || rawDensity === "comfort") {
        cardDensity.value = rawDensity
      }
      applyAppearanceCssVars()

      // Load known peers
      peers.value = Object.values(knownPeersRaw).map(p => normalizePeer(p, false))

      // Add or update self peer
      if (selfPeerRaw) {
        const selfNormalized = normalizePeer(selfPeerRaw, true)
        const idx = peers.value.findIndex(p => p.peerId === selfNormalized.peerId)
        if (idx >= 0) {
          peers.value[idx] = selfNormalized
        } else {
          peers.value.unshift(selfNormalized)
        }
      }

      // Normalize custom alerts
      const normalizedAlerts: Record<string, CustomAlert> = {}
      for (const [id, rawAlert] of Object.entries(customAlertsRaw)) {
        normalizedAlerts[id] = normalizeCustomAlert(rawAlert)
      }
      customAlerts.value = normalizedAlerts

      // Load alert history from storage
      try {
        const history = await invoke<any[]>("load_alert_history")
        alertHistory.value = history.map(normalizeHistoryAlert)
        recentAlerts.value = alertHistory.value.slice(0, 2)
      } catch {
        // History might not exist yet
      }

      // Start discovery
      await startDiscovery()
      await refreshSystemStatus()
    } catch (e) {
      error.value = typeof e === "string" ? e : (e as Error).message
      console.error("Failed to initialize:", e)
    } finally {
      loading.value = false
    }
  }

  // Discovery
  async function startDiscovery() {
    try {
      await invoke("announce_house")

      if (!discoveryListenerRegistered) {
        discoveryListenerRegistered = true
        await listen("peer-announced", (event) => {
          updatePeer(event.payload)
        })
        await listen("peer-left", (event) => {
          const leftPeerId = typeof event.payload === "string" ? event.payload : ""
          if (leftPeerId && leftPeerId !== selfPeerId.value) {
            peers.value = peers.value.filter(p => p.peerId !== leftPeerId)
          }
        })
      }

      if (houseId.value) {
        const discovered = await invoke<any[]>("discover_peers", { timeoutMs: 1500 })
        for (const peer of discovered) {
          const peerHouseId = peer.houseId ?? peer.house_id
          if (!peerHouseId || peerHouseId === houseId.value) {
            updatePeer(peer)
          }
        }
      }
    } catch (e) {
      console.error("Discovery failed:", e)
    }
  }

  function updatePeer(rawPeer: any) {
    const peer = normalizePeer(rawPeer, true)
    if (!peer.peerId) return
    const idx = peers.value.findIndex(p => p.peerId === peer.peerId)
    if (idx >= 0) {
      peers.value[idx] = { ...peers.value[idx], ...peer, isOnline: true }
    } else {
      peers.value.push({ ...peer, isOnline: true })
    }
  }

  // House creation
  async function createHouse(data: { name: string; pin: string; deviceName: string }) {
    loading.value = true
    error.value = null

    try {
      const result = await invoke<any>("create_house", {
        houseName: data.name,
        pin: data.pin,
        deviceName: data.deviceName
      })

      const newHouseId = result.houseId ?? result.house_id
      const newHouseName = result.houseName ?? result.house_name ?? data.name

      if (!newHouseId) {
        throw new Error("House creation did not return a house ID")
      }

      if (!selfPeerId.value) {
        const cfg = await invoke<any>("load_config")
        const selfRaw = cfg.selfPeer ?? cfg.self_peer
        if (selfRaw) {
          selfPeerId.value = selfRaw.peerId ?? selfRaw.peer_id ?? ""
        }
      }

      houseId.value = newHouseId
      houseName.value = newHouseName
      pin.value = data.pin
      selfName.value = data.deviceName

      ensureSelfPeerInList(data.deviceName)

      await invoke("announce_house")
    } catch (e) {
      error.value = typeof e === "string" ? e : (e as Error).message
      throw e
    } finally {
      loading.value = false
    }
  }

  // Join house
  async function joinHouse(data: { pin: string; deviceName: string }) {
    loading.value = true
    error.value = null

    try {
      const result = await invoke<any>("join_house", {
        pin: data.pin,
        deviceName: data.deviceName
      })

      const joinedHouseId = result.houseId ?? result.house_id
      const joinedHouseName = result.houseName ?? result.house_name ?? "Household"

      if (!joinedHouseId) {
        throw new Error("Join house did not return a house ID")
      }

      if (!selfPeerId.value) {
        const cfg = await invoke<any>("load_config")
        const selfRaw = cfg.selfPeer ?? cfg.self_peer
        if (selfRaw) {
          selfPeerId.value = selfRaw.peerId ?? selfRaw.peer_id ?? ""
        }
      }

      houseId.value = joinedHouseId
      houseName.value = joinedHouseName
      pin.value = data.pin
      selfName.value = data.deviceName

      ensureSelfPeerInList(data.deviceName)

      for (const peer of result.peers ?? []) {
        updatePeer(peer)
      }

      await invoke("announce_house")
    } catch (e) {
      error.value = typeof e === "string" ? e : (e as Error).message
      throw e
    } finally {
      loading.value = false
    }
  }

  // Voice recording
  const recordingStartPromises: Record<string, Promise<void> | undefined> = {}
  const recordingTimers: Record<string, ReturnType<typeof setInterval> | undefined> = {}

  async function startVoiceRecording(targetPeerId: string) {
    if (isRecording.value[targetPeerId]) return
    isRecording.value[targetPeerId] = true
    recordingSeconds.value[targetPeerId] = 0
    error.value = null

    if (recordingTimers[targetPeerId]) clearInterval(recordingTimers[targetPeerId])
    recordingTimers[targetPeerId] = setInterval(() => {
      recordingSeconds.value[targetPeerId] = (recordingSeconds.value[targetPeerId] || 0) + 1
    }, 1000)

    const startPromise = invoke("start_recording", { targetPeerId })
      .then(() => {})
      .catch((e) => {
        isRecording.value[targetPeerId] = false
        if (recordingTimers[targetPeerId]) {
          clearInterval(recordingTimers[targetPeerId])
          recordingTimers[targetPeerId] = undefined
        }
        error.value = typeof e === "string" ? e : (e as Error).message
        console.error("Recording failed:", e)
      })
    recordingStartPromises[targetPeerId] = startPromise
    await startPromise
  }

  async function stopVoiceRecording(targetPeerId: string) {
    if (!isRecording.value[targetPeerId]) return
    if (recordingStartPromises[targetPeerId]) {
      await recordingStartPromises[targetPeerId]
    }
    if (!isRecording.value[targetPeerId]) return
    isRecording.value[targetPeerId] = false
    if (recordingTimers[targetPeerId]) {
      clearInterval(recordingTimers[targetPeerId])
      recordingTimers[targetPeerId] = undefined
    }
    recordingSeconds.value[targetPeerId] = 0

    try {
      const audioData = await invoke<string>("stop_recording", { targetPeerId })
      if (audioData) {
        await sendVoiceClip(targetPeerId, audioData)
      }
    } catch (e) {
      error.value = typeof e === "string" ? e : (e as Error).message
      console.error("Stop recording failed:", e)
    }
  }

  async function sendVoiceClip(targetPeerId: string, audioData: string) {
    try {
      await invoke("send_voice_clip", { targetPeerId, audioData })

      // For self-test, Rust MessageHandler plays locally & emits "incoming-alert"
      if (targetPeerId !== selfPeerId.value) {
        const alert: HistoryAlert = {
          id: crypto.randomUUID(),
          senderId: selfPeerId.value,
          senderName: selfName.value,
          type: "voice",
          label: "Voice Note",
          timestamp: new Date().toISOString(),
          audioData
        }
        addToHistory(alert)
      }
    } catch (e) {
      const msg = typeof e === "string" ? e : (e as Error).message
      error.value = msg
      showToast(msg, "error")
      console.error("Send voice clip failed:", e)
    }
  }

  // Default alert
  async function sendDefaultAlert(targetPeerId: string) {
    try {
      await invoke("send_default_alert", { targetPeerId })

      if (targetPeerId !== selfPeerId.value) {
        const alert: HistoryAlert = {
          id: crypto.randomUUID(),
          senderId: selfPeerId.value,
          senderName: selfName.value,
          type: "sound",
          label: "Default Alert",
          timestamp: new Date().toISOString()
        }
        addToHistory(alert)
      }
    } catch (e) {
      const msg = typeof e === "string" ? e : (e as Error).message
      error.value = msg
      showToast(msg, "error")
      console.error("Send default alert failed:", e)
    }
  }

  // Custom alert
  async function sendCustomAlert(targetPeerId: string, alertId: string) {
    const alert = customAlerts.value[alertId]
    if (!alert) return

    try {
      await invoke("send_custom_alert", { targetPeerId, alertId })

      if (targetPeerId !== selfPeerId.value) {
        const historyAlert: HistoryAlert = {
          id: crypto.randomUUID(),
          senderId: selfPeerId.value,
          senderName: selfName.value,
          type: "sound",
          label: alert.name,
          timestamp: new Date().toISOString()
        }
        addToHistory(historyAlert)
      }
    } catch (e) {
      const msg = typeof e === "string" ? e : (e as Error).message
      error.value = msg
      showToast(msg, "error")
      console.error("Send custom alert failed:", e)
    }
  }

  // Custom alert management
  async function addCustomAlert(data: { peerId: string; name: string; audioData: string; format: string }) {
    try {
      const rawAlert = await invoke<any>("add_custom_alert", data)
      const newAlert = normalizeCustomAlert(rawAlert)
      customAlerts.value[newAlert.id] = newAlert
      showToast(`Saved "${newAlert.name}"`)
    } catch (e) {
      showToast("Failed to save alert", "error")
      console.error("Add custom alert failed:", e)
    }
  }

  async function deleteCustomAlert(alertId: string) {
    try {
      await invoke("delete_custom_alert", { alertId })
      delete customAlerts.value[alertId]
    } catch (e) {
      console.error("Delete custom alert failed:", e)
    }
  }

  // Peer management
  async function renamePeer(peerId: string, name: string) {
    try {
      await invoke("rename_peer", { peerId, name })
      const peer = peers.value.find(p => p.peerId === peerId)
      if (peer) peer.peerName = name
    } catch (e) {
      console.error("Rename peer failed:", e)
    }
  }

  // Settings
  async function setVolume(v: number) {
    volume.value = v
    await invoke("set_volume", { volume: v })
  }

  function applyAppearanceCssVars() {
    if (typeof document === "undefined") return
    const p = ACCENT_PALETTE[accentColor.value] || ACCENT_PALETTE.blue
    const rootStyle = document.documentElement.style
    rootStyle.setProperty("--user-blur", `${glassBlur.value}px`)
    rootStyle.setProperty("--user-darkness", `${glassDarkness.value}`)
    rootStyle.setProperty("--accent-primary", p.primary)
    rootStyle.setProperty("--accent-light", p.light)
    rootStyle.setProperty("--accent-deep", p.deep)
    rootStyle.setProperty("--accent-glow", p.glow)
  }

  async function updateAppearance(patch: {
    glassBlur?: number
    glassDarkness?: number
    accentColor?: AccentColorId
    cardDensity?: "compact" | "comfort"
  }) {
    if (typeof patch.glassBlur === "number") glassBlur.value = Math.max(0, Math.min(40, Math.round(patch.glassBlur)))
    if (typeof patch.glassDarkness === "number") glassDarkness.value = Math.max(0.15, Math.min(0.92, patch.glassDarkness))
    if (patch.accentColor) accentColor.value = patch.accentColor
    if (patch.cardDensity) cardDensity.value = patch.cardDensity

    // Apply immediately to :root so every component & overlay updates without lag
    applyAppearanceCssVars()

    try {
      await invoke("update_appearance", {
        glassBlur: glassBlur.value,
        glassDarkness: glassDarkness.value,
        accentColor: accentColor.value,
        cardDensity: cardDensity.value
      })
    } catch (e) {
      console.error("Failed to save appearance:", e)
    }
  }

  async function changePin(newPin: string) {
    if (newPin.length !== 4) return
    try {
      await invoke("change_pin", { newPin })
      pin.value = newPin
    } catch (e) {
      console.error("Change PIN failed:", e)
    }
  }

  async function setSelfName(name: string) {
    try {
      await invoke("update_self_name", { name })
      selfName.value = name
      const selfPeer = peers.value.find(p => p.peerId === selfPeerId.value)
      if (selfPeer) selfPeer.peerName = name
    } catch (e) {
      console.error("Set self name failed:", e)
    }
  }

  async function removePeer(peerId: string) {
    if (peerId === selfPeerId.value) return
    try {
      await invoke("remove_peer", { peerId })
      peers.value = peers.value.filter(p => p.peerId !== peerId)
      showToast("Member removed")
    } catch (e) {
      showToast("Failed to remove member", "error")
      console.error("Remove peer failed:", e)
    }
  }

  async function renameHouse(name: string) {
    const trimmed = name.trim()
    if (!trimmed) return
    try {
      await invoke("rename_house", { houseName: trimmed })
      houseName.value = trimmed
      showToast("House name updated")
    } catch (e) {
      showToast("Failed to update house name", "error")
      console.error("Rename house failed:", e)
    }
  }

  async function leaveHouse() {
    try {
      await invoke("leave_house")
      houseId.value = null
      houseName.value = ""
      pin.value = ""
      peers.value = []
      alertHistory.value = []
      recentAlerts.value = []
      error.value = null
      showToast("Left house")
    } catch (e) {
      showToast("Failed to leave house", "error")
      console.error("Leave house failed:", e)
    }
  }

  async function updateBehavior(patch: {
    autoPlay?: boolean
    showNotifications?: boolean
    alwaysOnTop?: boolean
    muted?: boolean
  }) {
    if (typeof patch.autoPlay === "boolean") autoPlay.value = patch.autoPlay
    if (typeof patch.showNotifications === "boolean") showNotifications.value = patch.showNotifications
    if (typeof patch.alwaysOnTop === "boolean") alwaysOnTop.value = patch.alwaysOnTop
    if (typeof patch.muted === "boolean") muted.value = patch.muted

    try {
      await invoke("update_behavior_settings", {
        autoPlay: autoPlay.value,
        showNotifications: showNotifications.value,
        alwaysOnTop: alwaysOnTop.value,
        muted: muted.value
      })
    } catch (e) {
      showToast("Failed to update setting", "error")
      console.error("Update behavior failed:", e)
    }
  }

  async function testSound() {
    try {
      await invoke("play_default_sound", { volume: volume.value })
    } catch (e) {
      showToast("Audio playback failed", "error")
      console.error("Test sound failed:", e)
    }
  }

  async function refreshPeers() {
    try {
      await invoke("announce_house")
      const found = await invoke<any[]>("discover_peers", { timeoutMs: 1800 })
      for (const peer of found ?? []) {
        const peerHouseId = peer.houseId ?? peer.house_id
        const pid = peer.peerId ?? peer.peer_id
        if (houseId.value && peerHouseId && peerHouseId !== houseId.value) {
          if (pid && pid !== selfPeerId.value) {
            peers.value = peers.value.filter(p => p.peerId !== pid)
          }
          continue
        }
        updatePeer(peer)
      }
      showToast(`Network scanned · ${onlinePeers.value.length} online`)
    } catch (e) {
      showToast("Network scan failed", "error")
      console.error("Refresh peers failed:", e)
    }
  }

  // History
  function addToHistory(alert: HistoryAlert) {
    alertHistory.value.unshift(alert)
    if (alertHistory.value.length > 20) {
      alertHistory.value = alertHistory.value.slice(0, 20)
    }
    recentAlerts.value = alertHistory.value.slice(0, 2)
    invoke("save_alert_history", {
      history: alertHistory.value.map(toRustHistoryAlert)
    }).catch(console.error)
  }

  function addRecentAlert(rawAlert: any) {
    addToHistory(normalizeHistoryAlert(rawAlert))
  }

  async function replayAlert(alert: HistoryAlert) {
    try {
      if (alert.audioData) {
        await invoke("play_audio", { audioData: alert.audioData, volume: volume.value })
      } else {
        await invoke("play_default_sound", { volume: volume.value })
      }
    } catch (e) {
      console.error("Replay failed:", e)
    }
  }

  async function refreshSystemStatus() {
    try {
      const status = await invoke<{
        launchOnStartup: boolean
        firewallAllowed: boolean
        exePath: string
        isDevBuild: boolean
      }>("get_system_integration_status")
      launchOnStartup.value = Boolean(status.launchOnStartup)
      firewallAllowed.value = Boolean(status.firewallAllowed)
      exePath.value = status.exePath || ""
      isDevBuild.value = Boolean(status.isDevBuild)
    } catch (e) {
      console.error("Failed to query system integration status:", e)
    }
  }

  async function toggleLaunchOnStartup(enabled: boolean) {
    try {
      const active = await invoke<boolean>("toggle_launch_on_startup", { enabled })
      launchOnStartup.value = active
      showToast(active ? "Launch on Startup enabled" : "Launch on Startup disabled")
    } catch (e) {
      showToast("Failed to update startup setting", "error")
      console.error("Launch on startup failed:", e)
    }
  }

  async function allowFirewallAccess() {
    try {
      const allowed = await invoke<boolean>("allow_firewall_access")
      firewallAllowed.value = allowed
      if (allowed) {
        showToast("Windows Firewall rule added")
      } else {
        showToast("Firewall rule could not be verified", "error")
      }
    } catch (e) {
      const msg = typeof e === "string" ? e : (e as Error).message
      showToast(msg || "Firewall permission cancelled", "error")
    }
  }

  async function clearAlertHistory() {
    alertHistory.value = []
    recentAlerts.value = []
    await invoke("save_alert_history", { history: [] })
  }

  return {
    // State
    houseId,
    houseName,
    pin,
    selfPeerId,
    selfName,
    peers,
    customAlerts,
    alertHistory,
    recentAlerts,
    volume,
    autoPlay,
    showNotifications,
    alwaysOnTop,
    muted,
    launchOnStartup,
    firewallAllowed,
    exePath,
    isDevBuild,
    glassBlur,
    glassDarkness,
    accentColor,
    cardDensity,
    isRecording,
    recordingSeconds,
    loading,
    error,
    toast,
    // Computed
    isInHouse,
    onlinePeers,
    otherPeers,
    // Actions
    initialize,
    createHouse,
    joinHouse,
    startVoiceRecording,
    stopVoiceRecording,
    sendDefaultAlert,
    sendCustomAlert,
    addCustomAlert,
    deleteCustomAlert,
    renamePeer,
    removePeer,
    renameHouse,
    leaveHouse,
    setVolume,
    updateAppearance,
    updateBehavior,
    refreshSystemStatus,
    toggleLaunchOnStartup,
    allowFirewallAccess,
    testSound,
    refreshPeers,
    changePin,
    setSelfName,
    showToast,
    addRecentAlert,
    replayAlert,
    clearAlertHistory,
    updatePeer
  }
})
