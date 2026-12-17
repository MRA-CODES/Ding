<script setup lang="ts">
import { ref, computed, nextTick, watch, onUnmounted } from "vue"
import { invoke } from "@tauri-apps/api/core"

interface Peer {
  peerId: string
  peerName: string
  peerType: "windows" | "android" | "unknown"
  isOnline: boolean
}

interface CustomAlert {
  id: string
  name: string
  audioData: string
  format: string
  createdAt: string
  createdBy: string
}

interface HistoryAlert {
  id: string
  senderId: string
  senderName: string
  type: "voice" | "sound" | "urgent"
  label: string
  timestamp: string
  audioData?: string
}

interface Props {
  peers: Peer[]
  selfPeerId: string
  selfRole?: "owner" | "admin" | "member"
  ownerPeerId?: string | null
  adminPeerIds?: string[]
  volume: number
  customAlerts: Record<string, CustomAlert>
  recentAlerts: HistoryAlert[]
  initialTab?: "members" | "alerts" | "history"
}

interface Emits {
  close: []
  renamePeer: [{ id: string; name: string }]
  toggleAdmin: [peerId: string]
  removePeer: [peerId: string]
  refreshPeers: []
  addCustomAlert: [{ peerId: string; name: string; audioData: string; format: string }]
  deleteCustomAlert: [alertId: string]
  replayAlert: [alert: HistoryAlert]
  clearHistory: []
}

const props = withDefaults(defineProps<Props>(), {
  initialTab: "members",
  selfRole: "owner",
  ownerPeerId: null,
  adminPeerIds: () => []
})
const emit = defineEmits<Emits>()

const activeTab = ref<"members" | "alerts" | "history">(props.initialTab)
watch(() => props.initialTab, (tab) => {
  activeTab.value = tab
})

const editingPeer = ref<string | null>(null)
const editName = ref("")

// Custom alert recorder state
const customAlertName = ref("")
const isRecordingCustom = ref(false)
const recordedAudioBase64 = ref("")
const recordingSeconds = ref(0)
const recorderError = ref<string | null>(null)
let recordTimer: ReturnType<typeof setInterval> | null = null
const CUSTOM_RECORD_KEY = "__custom_alert_recorder__"

const groupedCustomAlerts = computed(() => {
  const grouped: Record<string, CustomAlert[]> = {}
  for (const alert of Object.values(props.customAlerts)) {
    if (!grouped[alert.createdBy]) grouped[alert.createdBy] = []
    grouped[alert.createdBy].push(alert)
  }
  return grouped
})

async function toggleCustomRecord() {
  recorderError.value = null
  if (!isRecordingCustom.value) {
    try {
      recordedAudioBase64.value = ""
      recordingSeconds.value = 0
      isRecordingCustom.value = true
      await invoke("start_recording", { targetPeerId: CUSTOM_RECORD_KEY })
      recordTimer = setInterval(() => {
        recordingSeconds.value += 1
        if (recordingSeconds.value >= 15) {
          stopCustomRecord()
        }
      }, 1000)
    } catch (e) {
      isRecordingCustom.value = false
      recorderError.value = typeof e === "string" ? e : (e as Error).message
    }
  } else {
    await stopCustomRecord()
  }
}

async function stopCustomRecord() {
  if (!isRecordingCustom.value) return
  isRecordingCustom.value = false
  if (recordTimer) {
    clearInterval(recordTimer)
    recordTimer = null
  }
  try {
    const audio = await invoke<string>("stop_recording", { targetPeerId: CUSTOM_RECORD_KEY })
    if (audio) {
      recordedAudioBase64.value = audio
    } else {
      recorderError.value = "No audio captured. Check your microphone."
    }
  } catch (e) {
    recorderError.value = typeof e === "string" ? e : (e as Error).message
  }
}

async function previewRecordedAlert() {
  if (!recordedAudioBase64.value) return
  try {
    await invoke("play_audio", { audioData: recordedAudioBase64.value, volume: props.volume })
  } catch (e) {
    recorderError.value = typeof e === "string" ? e : (e as Error).message
  }
}

function saveRecordedAlert() {
  recorderError.value = null
  const name = customAlertName.value.trim()
  if (!name) {
    recorderError.value = "Enter a name (e.g., Dinner Ready)."
    return
  }
  if (!recordedAudioBase64.value) {
    recorderError.value = "Record a voice or sound clip first."
    return
  }
  emit("addCustomAlert", {
    peerId: props.selfPeerId,
    name,
    audioData: recordedAudioBase64.value,
    format: "wav"
  })
  customAlertName.value = ""
  recordedAudioBase64.value = ""
  recordingSeconds.value = 0
}

onUnmounted(() => {
  if (recordTimer) clearInterval(recordTimer)
  if (isRecordingCustom.value) {
    invoke("stop_recording", { targetPeerId: CUSTOM_RECORD_KEY }).catch(() => {})
  }
})

function startRename(peer: Peer) {
  editingPeer.value = peer.peerId
  editName.value = peer.peerName
  nextTick(() => {
    const input = document.getElementById(`edit-${peer.peerId}`) as HTMLInputElement | null
    input?.focus()
    input?.select()
  })
}

function saveRename(peerId: string) {
  if (editName.value.trim()) {
    emit("renamePeer", { id: peerId, name: editName.value.trim() })
  }
  editingPeer.value = null
  editName.value = ""
}

function handleKeydown(e: KeyboardEvent, peerId: string) {
  if (e.key === "Enter") saveRename(peerId)
  if (e.key === "Escape") { editingPeer.value = null; editName.value = "" }
}

function formatTime(timestamp: string): string {
  const date = new Date(timestamp)
  return date.toLocaleString([], {
    month: "short",
    day: "numeric",
    hour: "2-digit",
    minute: "2-digit"
  })
}

function getAlertTypeClass(type: string) {
  if (type === "voice") return "history-item__type--voice"
  if (type === "urgent") return "history-item__type--urgent"
  return "history-item__type--sound"
}

function getAlertTypeLabel(type: string) {
  if (type === "voice") return "VOICE"
  if (type === "urgent") return "URGENT"
  return "SOUND"
}

function roleLabel(peerId: string): string {
  if (!props.ownerPeerId) return peerId === props.selfPeerId ? "Owner" : ""
  if (peerId === props.ownerPeerId) return "Owner"
  if (props.adminPeerIds.includes(peerId)) return "Admin"
  return ""
}

function replayCustomAlert(alert: CustomAlert, peerId: string) {
  const senderName = props.peers.find(p => p.peerId === peerId)?.peerName || "Custom Alert"
  emit("replayAlert", {
    id: alert.id,
    senderId: peerId,
    senderName,
    type: "sound",
    label: alert.name,
    timestamp: alert.createdAt,
    audioData: alert.audioData
  })
}
</script>

<template>
  <div class="drawer animate-scale-in-spring">
    <div class="drawer__header" data-tauri-drag-region>
      <h2 class="drawer__title" data-tauri-drag-region>Manage House</h2>
      <button class="drawer__close" @click="emit('close')" aria-label="Close">
        <svg width="18" height="18" viewBox="0 0 24 24" stroke="currentColor" fill="none" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
          <line x1="18" y1="6" x2="6" y2="18" />
          <line x1="6" y1="6" x2="18" y2="18" />
        </svg>
      </button>
    </div>

    <div class="drawer__tabs" role="tablist">
      <button
        class="drawer__tab"
        :class="{ 'drawer__tab--active': activeTab === 'members' }"
        @click="activeTab = 'members'"
        role="tab"
        :aria-selected="activeTab === 'members'"
      >
        Members ({{ props.peers.length }})
      </button>
      <button
        class="drawer__tab"
        :class="{ 'drawer__tab--active': activeTab === 'alerts' }"
        @click="activeTab = 'alerts'"
        role="tab"
        :aria-selected="activeTab === 'alerts'"
      >
        Custom Alerts ({{ Object.keys(props.customAlerts).length }})
      </button>
      <button
        class="drawer__tab"
        :class="{ 'drawer__tab--active': activeTab === 'history' }"
        @click="activeTab = 'history'"
        role="tab"
        :aria-selected="activeTab === 'history'"
      >
        History ({{ props.recentAlerts.length }})
      </button>
    </div>

    <div class="drawer__content">
      <!-- Members Tab -->
      <div v-if="activeTab === 'members'" class="drawer__section">
        <div style="display: flex; justify-content: space-between; align-items: center;">
          <h3 class="drawer__section-title">Household Members</h3>
          <button class="btn btn--compact" @click="emit('refreshPeers')" style="padding: 3px 9px; font-size: 11px;">
            Scan LAN
          </button>
        </div>
        <div class="drawer__list">
          <div
            v-for="peer in props.peers"
            :key="peer.peerId"
            class="history-item"
          >
            <div class="history-item__left">
              <div style="display: flex; align-items: center; gap: 8px;">
                <div
                  class="member-card__status"
                  :class="peer.isOnline ? 'member-card__status--online' : 'member-card__status--offline'"
                  style="width: 10px; height: 10px;"
                ></div>
                <span v-if="editingPeer === peer.peerId">
                  <input
                    :id="`edit-${peer.peerId}`"
                    type="text"
                    v-model="editName"
                    @keydown="handleKeydown($event, peer.peerId)"
                    @blur="saveRename(peer.peerId)"
                    class="form-input"
                    style="width: 150px; padding: 5px 10px; font-size: 13px;"
                  />
                </span>
                <span v-else class="history-item__sender" @dblclick="startRename(peer)" style="cursor: text;">
                  {{ peer.peerName }}
                </span>
                <span v-if="peer.peerId === props.selfPeerId" class="you-badge">YOU</span>
              </div>
              <div class="history-item__meta">
                <span v-if="roleLabel(peer.peerId)" class="history-item__type" style="background: rgba(10,132,255,0.2); color: #7cc0ff;">
                  {{ roleLabel(peer.peerId).toUpperCase() }}
                </span>
                <span class="history-item__type" :class="getAlertTypeClass(peer.peerType)">
                  {{ peer.peerType.toUpperCase() }}
                </span>
                <span class="history-item__time">{{ peer.isOnline ? "Online" : "Offline" }}</span>
              </div>
            </div>
            <div style="display: flex; align-items: center; gap: 6px;">
              <button
                v-if="props.selfRole === 'owner' && peer.peerId !== props.selfPeerId && editingPeer !== peer.peerId"
                type="button"
                class="btn btn--compact"
                :class="{ 'btn--primary': props.adminPeerIds.includes(peer.peerId) }"
                @click="emit('toggleAdmin', peer.peerId)"
                style="padding: 2px 8px; font-size: 10px;"
                :title="props.adminPeerIds.includes(peer.peerId) ? 'Remove Admin' : 'Make Admin'"
              >
                {{ props.adminPeerIds.includes(peer.peerId) ? "Admin" : "+ Admin" }}
              </button>
              <button
                v-if="editingPeer !== peer.peerId"
                class="history-item__replay"
                @click="startRename(peer)"
                aria-label="Rename"
                title="Rename"
              >
                <svg viewBox="0 0 24 24" stroke="currentColor" fill="none" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M11 4H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7" />
                  <path d="M18.5 2.5a2.121 2.121 0 0 1 3 3L12 15l-4 1 1-4 9.5-9.5z" />
                </svg>
              </button>
              <button
                v-if="peer.peerId !== props.selfPeerId && editingPeer !== peer.peerId"
                class="history-item__delete"
                @click="emit('removePeer', peer.peerId)"
                aria-label="Remove member"
                title="Remove member"
              >
                <svg width="14" height="14" viewBox="0 0 24 24" stroke="currentColor" fill="none" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                  <polyline points="3 6 5 6 21 6" />
                  <path d="M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6m3 0V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2" />
                </svg>
              </button>
            </div>
          </div>
        </div>
      </div>

      <!-- Custom Alerts Tab -->
      <div v-if="activeTab === 'alerts'" class="drawer__section">
        <h3 class="drawer__section-title">+ Record New Custom Alert</h3>
        <div class="custom-recorder">
          <input
            type="text"
            v-model="customAlertName"
            class="form-input"
            placeholder="Alert name (e.g., Dinner Ready)"
            maxlength="30"
          />
          <div class="custom-recorder__controls">
            <button
              type="button"
              class="btn"
              :class="{ 'btn--recording': isRecordingCustom }"
              @click="toggleCustomRecord"
              style="flex: 1;"
            >
              <svg width="14" height="14" viewBox="0 0 24 24" stroke="currentColor" fill="none" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
                <path d="M12 2a3 3 0 0 0-3 3v7a3 3 0 0 0 6 0V5a3 3 0 0 0-3-3z" />
                <path d="M19 10v2a7 7 0 0 1-14 0v-2" />
                <line x1="12" y1="19" x2="12" y2="22" />
              </svg>
              <span>{{ isRecordingCustom ? `Stop (${recordingSeconds}s)` : (recordedAudioBase64 ? "Re-record" : "Tap to Record") }}</span>
            </button>
            <button
              v-if="recordedAudioBase64 && !isRecordingCustom"
              type="button"
              class="btn-icon"
              @click="previewRecordedAlert"
              aria-label="Preview recorded alert"
              title="Preview"
            >
              <svg viewBox="0 0 24 24">
                <polygon points="5 3 19 12 5 21 5 3" />
              </svg>
            </button>
            <button
              type="button"
              class="btn btn--primary"
              :disabled="isRecordingCustom || !recordedAudioBase64 || !customAlertName.trim()"
              @click="saveRecordedAlert"
            >
              Save
            </button>
          </div>
          <p v-if="recorderError" class="form-error" style="text-align: left;">{{ recorderError }}</p>
        </div>

        <h3 class="drawer__section-title" style="margin-top: 16px;">Saved Custom Alerts</h3>
        <div v-if="Object.keys(props.customAlerts).length === 0" class="drawer__empty">
          No custom alerts saved yet. Record one above!
        </div>
        <template v-else>
          <div
            v-for="(alerts, peerId) in groupedCustomAlerts"
            :key="peerId"
            class="drawer__section"
            style="margin-bottom: var(--space-md);"
          >
            <h4 class="drawer__section-title" style="font-size: 11px; margin-bottom: var(--space-xs);">
              By {{ props.peers.find(p => p.peerId === peerId)?.peerName || "You" }}
            </h4>
            <div class="drawer__list">
              <div
                v-for="alert in alerts"
                :key="alert.id"
                class="history-item"
              >
                <div class="history-item__left">
                  <span class="history-item__sender">{{ alert.name }}</span>
                  <div class="history-item__meta">
                    <span class="history-item__type history-item__type--sound">
                      {{ alert.format.toUpperCase() }}
                    </span>
                    <span class="history-item__time">{{ formatTime(alert.createdAt) }}</span>
                  </div>
                </div>
                <div style="display: flex; gap: 4px;">
                  <button
                    class="history-item__replay"
                    @click="replayCustomAlert(alert, peerId)"
                    aria-label="Replay"
                    title="Replay"
                  >
                    <svg viewBox="0 0 24 24" stroke="currentColor" fill="none" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                      <polygon points="5 3 19 12 5 21 5 3" />
                    </svg>
                  </button>
                  <button
                    class="history-item__delete"
                    @click="emit('deleteCustomAlert', alert.id)"
                    aria-label="Delete"
                    title="Delete"
                  >
                    <svg viewBox="0 0 24 24" stroke="currentColor" fill="none" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                      <polyline points="3 6 5 6 21 6" />
                      <path d="M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6m3 0V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2" />
                    </svg>
                  </button>
                </div>
              </div>
            </div>
          </div>
        </template>
      </div>

      <!-- History Tab -->
      <div v-if="activeTab === 'history'" class="drawer__section">
        <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: var(--space-md);">
          <h3 class="drawer__section-title" style="margin: 0;">Alert History</h3>
          <button
            v-if="props.recentAlerts.length > 0"
            class="btn btn--danger"
            @click="emit('clearHistory')"
            style="font-size: 11px; padding: 4px 12px;"
          >
            Clear History
          </button>
        </div>
        <div v-if="props.recentAlerts.length === 0" class="drawer__empty">
          No alerts yet
        </div>
        <div v-else class="drawer__list">
          <div
            v-for="alert in props.recentAlerts"
            :key="alert.id"
            class="history-item"
          >
            <div class="history-item__left">
              <span class="history-item__sender">{{ alert.senderName }}</span>
              <div class="history-item__meta">
                <span class="history-item__type" :class="getAlertTypeClass(alert.type)">
                  {{ getAlertTypeLabel(alert.type) }}
                </span>
                <span class="history-item__time">{{ formatTime(alert.timestamp) }}</span>
              </div>
            </div>
            <button
              class="history-item__replay"
              @click="emit('replayAlert', alert)"
              aria-label="Replay"
              title="Replay"
            >
              <svg viewBox="0 0 24 24" stroke="currentColor" fill="none" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <polygon points="5 3 19 12 5 21 5 3" />
              </svg>
            </button>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>
