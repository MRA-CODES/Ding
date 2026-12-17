import { defineStore } from "pinia"
import { ref, computed } from "vue"
import { invoke } from "@tauri-apps/api/core"
import { listen } from "@tauri-apps/api/event"

export type AccentColorId = "blue" | "emerald" | "amber" | "violet"
export type GlassStyleId = "frosted" | "clear_glow"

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

export type HouseRole = "owner" | "admin" | "member"

export interface SavedHouseProfile {
  houseId: string
  houseName: string
  ownerPeerId: string | null
  adminPeerIds: string[]
  plainPin: string
  memberCount: number
  lastUsedAt: string
}

export interface HistoryAlert {
  id: string
  senderId: string
  senderName: string
  type: "voice" | "sound" | "urgent"
  label: string
  timestamp: string
  audioData?: string
}

export function friendlyErrorMessage(err: unknown, deviceName?: string): string {
  const raw = typeof err === "string" ? err : (err as Error)?.message || ""
  const lower = raw.toLowerCase()
  const label = deviceName?.trim() || "Device"
  if (
    lower.includes("timed out") ||
    lower.includes("refused") ||
    lower.includes("unreachable") ||
    lower.includes("offline") ||
    lower.includes("failed to connect") ||
    lower.includes("no network address")
  ) {
    return `${label} is offline`
  }
  return raw || `${label} is offline`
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
  const rawType = raw.type
  return {
    id: raw.id ?? crypto.randomUUID(),
    senderId: raw.senderId ?? raw.sender_id ?? "",
    senderName: raw.senderName ?? raw.sender_name ?? "Unknown",
    type: rawType === "voice" ? "voice" : rawType === "urgent" ? "urgent" : "sound",
    label: raw.label ?? "Alert",
    timestamp: raw.timestamp ?? new Date().toISOString(),
    audioData: raw.audioData ?? raw.audio_data ?? undefined
  }
}

function normalizeSavedHouse(raw: any): SavedHouseProfile {
  const house = raw.house ?? {}
  const peersObj = raw.knownPeers ?? raw.known_peers ?? {}
  return {
    houseId: house.houseId ?? house.house_id ?? "",
    houseName: house.houseName ?? house.house_name ?? "Household",
    ownerPeerId: house.ownerPeerId ?? house.owner_peer_id ?? null,
    adminPeerIds: house.adminPeerIds ?? house.admin_peer_ids ?? [],
    plainPin: raw.plainPin ?? raw.plain_pin ?? "",
    memberCount: Object.keys(peersObj).length + 1,
    lastUsedAt: raw.lastUsedAt ?? raw.last_used_at ?? new Date().toISOString()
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
  const ownerPeerId = ref<string | null>(null)
  const adminPeerIds = ref<string[]>([])
  const savedHouses = ref<SavedHouseProfile[]>([])
  const pinnedQuickPeerId = ref<string | null>(null)
  const peerDingCounts = ref<Record<string, number>>({})
  const tutorialCompleted = ref(true)
  const showTutorial = ref(false)
  const isUrgentPlaying = ref(false)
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
  const glassStyle = ref<GlassStyleId>("frosted")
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

  function roleForPeer(peerId: string): HouseRole {
    if (!ownerPeerId.value) return "owner" // Legacy house backward-compat
    if (peerId === ownerPeerId.value) return "owner"
    if (adminPeerIds.value.includes(peerId)) return "admin"
    return "member"
  }

  const selfRole = computed<HouseRole>(() => roleForPeer(selfPeerId.value))
  const canEditHouse = computed(() => selfRole.value === "owner" || selfRole.value === "admin")

  const quickTargetPeer = computed<Peer | null>(() => {
    const others = otherPeers.value
    if (others.length === 0) return null
    if (pinnedQuickPeerId.value) {
      return others.find(p => p.peerId === pinnedQuickPeerId.value) ?? others[0]
    }
    // Only when never explicitly set: pick most-dinged person
    let best = others[0]
    let bestCount = peerDingCounts.value[best.peerId] ?? 0
    for (const p of others) {
      const c = peerDingCounts.value[p.peerId] ?? 0
      if (c > bestCount) {
        best = p
        bestCount = c
      }
    }
    return best
  })

  function applyConfigSnapshot(config: any) {
    const house = config.house
    const selfPeerRaw = config.selfPeer ?? config.self_peer
    const knownPeersRaw = config.knownPeers ?? config.known_peers ?? {}
    const customAlertsRaw = config.customAlerts ?? config.custom_alerts ?? {}
    const settingsRaw = config.settings ?? {}
    const savedRaw = config.savedHouses ?? config.saved_houses ?? []
    const countsRaw = config.peerDingCounts ?? config.peer_ding_counts ?? {}

    if (house) {
      houseId.value = house.houseId ?? house.house_id ?? null
      houseName.value = house.houseName ?? house.house_name ?? ""
      ownerPeerId.value = house.ownerPeerId ?? house.owner_peer_id ?? null
      adminPeerIds.value = house.adminPeerIds ?? house.admin_peer_ids ?? []
    } else {
      houseId.value = null
      houseName.value = ""
      ownerPeerId.value = null
      adminPeerIds.value = []
    }

    if (selfPeerRaw) {
      selfPeerId.value = selfPeerRaw.peerId ?? selfPeerRaw.peer_id ?? ""
      selfName.value = selfPeerRaw.peerName ?? selfPeerRaw.peer_name ?? ""
    }

    savedHouses.value = Array.isArray(savedRaw) ? savedRaw.map(normalizeSavedHouse) : []
    const activeSaved = savedHouses.value.find(s => s.houseId === houseId.value)
    if (activeSaved?.plainPin) {
      pin.value = activeSaved.plainPin
    }
    peerDingCounts.value = countsRaw || {}
    pinnedQuickPeerId.value = settingsRaw.pinnedQuickPeerId ?? settingsRaw.pinned_quick_peer_id ?? null
    tutorialCompleted.value = Boolean(settingsRaw.tutorialCompleted ?? settingsRaw.tutorial_completed ?? false)
    if (houseId.value && !tutorialCompleted.value) {
      showTutorial.value = true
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
    const rawGlassStyle = settingsRaw.glassStyle ?? settingsRaw.glass_style
    if (typeof rawBlur === "number") glassBlur.value = Math.max(0, Math.min(40, rawBlur))
    if (typeof rawDarkness === "number") glassDarkness.value = Math.max(0.15, Math.min(0.92, rawDarkness))
    if (rawAccent === "blue" || rawAccent === "emerald" || rawAccent === "amber" || rawAccent === "violet") {
      accentColor.value = rawAccent
    }
    if (rawDensity === "compact" || rawDensity === "comfort") {
      cardDensity.value = rawDensity
    }
    glassStyle.value = rawGlassStyle === "clear_glow" ? "clear_glow" : "frosted"
    applyAppearanceCssVars()

    peers.value = Object.values(knownPeersRaw).map(p => normalizePeer(p, false))
    if (selfPeerRaw) {
      const selfNormalized = normalizePeer(selfPeerRaw, true)
      const idx = peers.value.findIndex(p => p.peerId === selfNormalized.peerId)
      if (idx >= 0) {
        peers.value[idx] = selfNormalized
      } else {
        peers.value.unshift(selfNormalized)
      }
    }

    const normalizedAlerts: Record<string, CustomAlert> = {}
    for (const [id, rawAlert] of Object.entries(customAlertsRaw)) {
      normalizedAlerts[id] = normalizeCustomAlert(rawAlert)
    }
    customAlerts.value = normalizedAlerts
  }

  // Initialize from stored config
  async function initialize() {
    loading.value = true
    error.value = null

    try {
      const config = await invoke<any>("load_config")
      applyConfigSnapshot(config)

      // Mark already-discovered live peers as online immediately
      try {
        const onlineIds = await invoke<string[]>("get_online_peer_ids")
        for (const p of peers.value) {
          if (p.peerId !== selfPeerId.value && onlineIds.includes(p.peerId)) {
            p.isOnline = true
          }
        }
      } catch {
        // Ignore if not available
      }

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
        await listen("peer-offline", (event) => {
          const offlineId = typeof event.payload === "string" ? event.payload : ""
          const target = peers.value.find(p => p.peerId === offlineId)
          if (target && target.peerId !== selfPeerId.value) {
            target.isOnline = false
          }
        })
        await listen("peer-left", (event) => {
          const leftPeerId = typeof event.payload === "string" ? event.payload : ""
          if (leftPeerId && leftPeerId !== selfPeerId.value) {
            peers.value = peers.value.filter(p => p.peerId !== leftPeerId)
          }
        })
        await listen("house-synced", (event) => {
          const h = event.payload as any
          if (h) {
            houseName.value = h.houseName ?? h.house_name ?? houseName.value
            ownerPeerId.value = h.ownerPeerId ?? h.owner_peer_id ?? ownerPeerId.value
            adminPeerIds.value = h.adminPeerIds ?? h.admin_peer_ids ?? adminPeerIds.value
          }
        })
        await listen("urgent-state", (event) => {
          isUrgentPlaying.value = Boolean(event.payload)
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

      if (!newHouseId) {
        throw new Error("House creation did not return a house ID")
      }

      const cfg = await invoke<any>("load_config")
      applyConfigSnapshot(cfg)
      pin.value = data.pin

      await invoke("announce_house")
    } catch (e) {
      error.value = friendlyErrorMessage(e)
      throw e
    } finally {
      loading.value = false
    }
  }

  // Join house
  async function joinHouse(data: { pin: string; deviceName: string; preferredHouseId?: string | null }) {
    loading.value = true
    error.value = null

    try {
      const result = await invoke<any>("join_house", {
        pin: data.pin,
        deviceName: data.deviceName,
        preferredHouseId: data.preferredHouseId ?? null
      })

      const joinedHouseId = result.houseId ?? result.house_id
      if (!joinedHouseId) {
        throw new Error("Join house did not return a house ID")
      }

      const cfg = await invoke<any>("load_config")
      applyConfigSnapshot(cfg)
      pin.value = data.pin

      for (const peer of result.peers ?? []) {
        updatePeer(peer)
      }

      await invoke("announce_house")
    } catch (e) {
      error.value = friendlyErrorMessage(e)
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
        const msg = typeof e === "string" ? e : (e as Error).message
        error.value = msg
        showToast(msg || "Mic unavailable", "error")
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
      } else {
        showToast("No audio captured — check mic", "error")
      }
    } catch (e) {
      const msg = typeof e === "string" ? e : (e as Error).message
      error.value = msg
      showToast(msg || "Recording failed", "error")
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
      const peerName = peers.value.find(p => p.peerId === targetPeerId)?.peerName
      const msg = friendlyErrorMessage(e, peerName)
      error.value = msg
      showToast(msg, "error")
      console.error("Send voice clip failed:", e)
    }
  }

  // Default alert
  async function sendDefaultAlert(targetPeerId: string) {
    const targetName = peers.value.find(p => p.peerId === targetPeerId)?.peerName
    try {
      await invoke("send_default_alert", { targetPeerId })

      if (targetPeerId !== selfPeerId.value) {
        peerDingCounts.value[targetPeerId] = (peerDingCounts.value[targetPeerId] ?? 0) + 1
        const alert: HistoryAlert = {
          id: crypto.randomUUID(),
          senderId: selfPeerId.value,
          senderName: selfName.value,
          type: "sound",
          label: "Default Alert",
          timestamp: new Date().toISOString()
        }
        addToHistory(alert)
        showToast(`Dinged ${targetName || "device"}`)
      }
    } catch (e) {
      const msg = friendlyErrorMessage(e, targetName)
      error.value = msg
      showToast(msg, "error")
      console.error("Send default alert failed:", e)
    }
  }

  async function sendDingAll() {
    const others = otherPeers.value
    if (others.length === 0) {
      showToast("No other household devices yet")
      return
    }
    const targets = onlinePeers.value.filter(p => p.peerId !== selfPeerId.value)
    const dispatchList = targets.length > 0 ? targets : others
    const results = await Promise.allSettled(
      dispatchList.map(p => invoke("send_default_alert", { targetPeerId: p.peerId }))
    )
    const okCount = results.filter(r => r.status === "fulfilled").length
    const failCount = results.length - okCount
    if (okCount > 0) {
      addToHistory({
        id: crypto.randomUUID(),
        senderId: selfPeerId.value,
        senderName: selfName.value,
        type: "sound",
        label: `Ding All (${okCount})`,
        timestamp: new Date().toISOString()
      })
      showToast(failCount > 0 ? `Dinged ${okCount} · ${failCount} offline` : `Dinged ${okCount} device${okCount > 1 ? "s" : ""}`)
    } else {
      showToast("All household devices are offline", "error")
    }
  }

  let urgentSendingActive = false
  let urgentQueuedCount = 0

  async function dispatchSingleEmergency(): Promise<boolean> {
    const others = otherPeers.value
    if (others.length === 0) {
      showToast("No other household devices yet")
      return false
    }
    const targets = onlinePeers.value.filter(p => p.peerId !== selfPeerId.value)
    const dispatchList = targets.length > 0 ? targets : others
    const results = await Promise.allSettled(
      dispatchList.map(p => invoke("send_urgent_alert", { targetPeerId: p.peerId }))
    )
    const okCount = results.filter(r => r.status === "fulfilled").length
    const failCount = results.length - okCount
    if (okCount > 0) {
      addToHistory({
        id: crypto.randomUUID(),
        senderId: selfPeerId.value,
        senderName: selfName.value,
        type: "urgent",
        label: "Emergency",
        timestamp: new Date().toISOString()
      })
      showToast(failCount > 0 ? `Emergency -> ${okCount} · ${failCount} offline` : `Emergency sent to ${okCount} device${okCount > 1 ? "s" : ""}`)
      return true
    } else {
      showToast("All household devices are offline", "error")
      return false
    }
  }

  async function sendUrgentAll() {
    if (urgentSendingActive) {
      if (urgentQueuedCount < 3) {
        urgentQueuedCount += 1
        showToast(`Emergency queued (${urgentQueuedCount} next after current finishes)`)
      }
      return
    }
    urgentSendingActive = true
    try {
      while (true) {
        const sent = await dispatchSingleEmergency()
        if (!sent) {
          urgentQueuedCount = 0
          break
        }
        // Hold current 10s Emergency window before draining next queued Emergency sequentially
        await new Promise(resolve => setTimeout(resolve, 10_200))
        if (urgentQueuedCount <= 0) break
        urgentQueuedCount -= 1
      }
    } finally {
      urgentSendingActive = false
    }
  }

  async function stopUrgentPlayback() {
    urgentQueuedCount = 0
    isUrgentPlaying.value = false
    await invoke("stop_urgent_playback").catch(() => {})
  }

  async function sendQuickPersonAlert() {
    const target = quickTargetPeer.value
    if (!target) {
      await sendDefaultAlert(selfPeerId.value)
      return
    }
    await sendDefaultAlert(target.peerId)
  }

  // Custom alert
  async function sendCustomAlert(targetPeerId: string, alertId: string) {
    const alert = customAlerts.value[alertId]
    if (!alert) return
    const targetName = peers.value.find(p => p.peerId === targetPeerId)?.peerName

    try {
      await invoke("send_custom_alert", { targetPeerId, alertId })

      if (targetPeerId !== selfPeerId.value) {
        peerDingCounts.value[targetPeerId] = (peerDingCounts.value[targetPeerId] ?? 0) + 1
        const historyAlert: HistoryAlert = {
          id: crypto.randomUUID(),
          senderId: selfPeerId.value,
          senderName: selfName.value,
          type: "sound",
          label: alert.name,
          timestamp: new Date().toISOString()
        }
        addToHistory(historyAlert)
        showToast(`Sent "${alert.name}" to ${targetName || "device"}`)
      }
    } catch (e) {
      const msg = friendlyErrorMessage(e, targetName)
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
    glassStyle?: GlassStyleId
  }) {
    if (typeof patch.glassBlur === "number") glassBlur.value = Math.max(0, Math.min(40, Math.round(patch.glassBlur)))
    if (typeof patch.glassDarkness === "number") glassDarkness.value = Math.max(0.15, Math.min(0.92, patch.glassDarkness))
    if (patch.accentColor) accentColor.value = patch.accentColor
    if (patch.cardDensity) cardDensity.value = patch.cardDensity
    if (patch.glassStyle) glassStyle.value = patch.glassStyle

    // Apply immediately to :root so every component & overlay updates without lag
    applyAppearanceCssVars()

    try {
      await invoke("update_appearance", {
        glassBlur: glassBlur.value,
        glassDarkness: glassDarkness.value,
        accentColor: accentColor.value,
        cardDensity: cardDensity.value,
        glassStyle: glassStyle.value
      })
    } catch (e) {
      console.error("Failed to save appearance:", e)
    }
  }

  async function quitWidget() {
    try {
      await invoke("quit_app")
    } catch (e) {
      console.error("Quit failed:", e)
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
      const entry = savedHouses.value.find(s => s.houseId === houseId.value)
      if (entry) entry.houseName = trimmed
      showToast("House renamed cleanly across members")
    } catch (e) {
      showToast(friendlyErrorMessage(e), "error")
      console.error("Rename house failed:", e)
    }
  }

  async function togglePeerAdmin(peerId: string) {
    try {
      const updated = await invoke<any>("toggle_peer_admin", { peerId })
      applyConfigSnapshot(updated)
      showToast("Member permissions updated")
    } catch (e) {
      showToast(friendlyErrorMessage(e), "error")
    }
  }

  async function switchHouse(targetHouseId: string) {
    try {
      const updated = await invoke<any>("switch_house", { houseId: targetHouseId })
      applyConfigSnapshot(updated)
      showToast(`Switched to ${houseName.value}`)
      await refreshPeers()
    } catch (e) {
      showToast(friendlyErrorMessage(e), "error")
    }
  }

  async function prepareAddAnotherHouse() {
    try {
      await invoke("prepare_add_another_house")
      const cfg = await invoke<any>("load_config")
      applyConfigSnapshot(cfg)
    } catch (e) {
      showToast(friendlyErrorMessage(e), "error")
    }
  }

  async function forgetSavedHouse(targetHouseId: string) {
    try {
      const updated = await invoke<any>("forget_saved_house", { houseId: targetHouseId })
      applyConfigSnapshot(updated)
      showToast("Removed saved house")
    } catch (e) {
      showToast(friendlyErrorMessage(e), "error")
    }
  }

  async function setPinnedQuickPeer(peerId: string | null) {
    pinnedQuickPeerId.value = peerId
    try {
      await invoke("set_pinned_quick_peer", { peerId })
      showToast(peerId ? "Quick button pinned" : "Quick button set to Auto")
    } catch (e) {
      showToast(friendlyErrorMessage(e), "error")
    }
  }

  async function completeTutorial() {
    showTutorial.value = false
    tutorialCompleted.value = true
    await invoke("set_tutorial_completed", { completed: true }).catch(() => {})
  }

  function openTutorial() {
    showTutorial.value = true
  }

  async function leaveHouse() {
    try {
      await invoke("leave_house")
      const cfg = await invoke<any>("load_config")
      applyConfigSnapshot(cfg)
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
    ownerPeerId,
    adminPeerIds,
    savedHouses,
    pinnedQuickPeerId,
    peerDingCounts,
    tutorialCompleted,
    showTutorial,
    isUrgentPlaying,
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
    glassStyle,
    isRecording,
    recordingSeconds,
    loading,
    error,
    toast,
    // Computed
    isInHouse,
    onlinePeers,
    otherPeers,
    selfRole,
    canEditHouse,
    quickTargetPeer,
    roleForPeer,
    // Actions
    initialize,
    createHouse,
    joinHouse,
    startVoiceRecording,
    stopVoiceRecording,
    sendDefaultAlert,
    sendDingAll,
    sendUrgentAll,
    stopUrgentPlayback,
    sendQuickPersonAlert,
    sendCustomAlert,
    addCustomAlert,
    deleteCustomAlert,
    renamePeer,
    togglePeerAdmin,
    removePeer,
    renameHouse,
    switchHouse,
    prepareAddAnotherHouse,
    forgetSavedHouse,
    setPinnedQuickPeer,
    completeTutorial,
    openTutorial,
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
    updatePeer,
    quitWidget
  }
})
