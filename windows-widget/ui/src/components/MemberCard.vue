<script setup lang="ts">
import { ref, computed, onMounted, onUnmounted } from "vue"

interface Peer {
  peerId: string
  peerName: string
  peerType: "windows" | "android" | "unknown"
  isOnline: boolean
  apiPort: number
  wsPort: number
  lastSeen: string
}

interface CustomAlert {
  id: string
  name: string
  audioData: string
  format: string
  createdAt: string
  createdBy: string
}

interface Props {
  peer: Peer
  isSelf: boolean
  role?: "owner" | "admin" | "member"
  isRecording?: boolean
  recordingSeconds?: number
  customAlerts: CustomAlert[]
}

interface Emits {
  micClick: [peerId: string]
  micStop: [peerId: string]
  alertClick: [peerId: string]
  customAlertClick: [peerId: string, alertId: string]
  createAlertClick: []
}

const props = withDefaults(defineProps<Props>(), {
  role: "member",
  isRecording: false,
  recordingSeconds: 0
})
const emit = defineEmits<Emits>()

const showDropdown = ref(false)
const splitRef = ref<HTMLElement | null>(null)
const sendPulse = ref(false)

const formattedRecTime = computed(() => {
  const s = props.recordingSeconds ?? 0
  const mins = Math.floor(s / 60)
  const rem = s % 60
  return `${mins}:${rem.toString().padStart(2, "0")}`
})

function handleMicToggle() {
  if (props.isRecording) {
    emit("micStop", props.peer.peerId)
  } else {
    emit("micClick", props.peer.peerId)
  }
}

function handleAlertClick() {
  sendPulse.value = true
  setTimeout(() => { sendPulse.value = false }, 180)
  emit("alertClick", props.peer.peerId)
}

function handleCustomAlertClick(alertId: string) {
  showDropdown.value = false
  emit("customAlertClick", props.peer.peerId, alertId)
}

function handleCreateNewClick() {
  showDropdown.value = false
  emit("createAlertClick")
}

function handleClickOutside(event: MouseEvent) {
  const target = event.target as HTMLElement
  if (splitRef.value && !splitRef.value.contains(target)) {
    showDropdown.value = false
  }
}

onMounted(() => {
  document.addEventListener("click", handleClickOutside)
})

onUnmounted(() => {
  document.removeEventListener("click", handleClickOutside)
})
</script>

<template>
  <div class="member-card" :class="{ 'member-card--dropdown-open': showDropdown }">
    <div class="member-card__left">
      <div
        class="member-card__status"
        :class="props.peer.isOnline ? 'member-card__status--online' : 'member-card__status--offline'"
        :title="props.peer.isOnline ? 'Online' : 'Offline'"
      ></div>
      <span class="member-card__name">
        {{ props.peer.peerName }}
        <span v-if="props.isSelf" class="self-badge">You</span>
        <span v-else-if="props.role !== 'member'" class="role-badge">{{ props.role }}</span>
      </span>
    </div>

    <div class="member-card__center">
      <span v-if="props.isRecording" class="rec-timer-pill">
        {{ formattedRecTime }}
      </span>
      <button
        type="button"
        class="btn-mic"
        :class="{ 'btn-mic--recording': props.isRecording }"
        @click.stop="handleMicToggle"
        :aria-label="props.isRecording ? 'Stop and send voice note' : (props.isSelf ? 'Click to test voice recording' : 'Click to record voice message')"
        :title="props.isRecording ? 'Click again to stop & send' : (props.isSelf ? 'Click to record test voice (click again to send)' : 'Click to record voice (click again to send)')"
      >
        <svg viewBox="0 0 24 24">
          <path d="M12 2a3 3 0 0 0-3 3v7a3 3 0 0 0 6 0V5a3 3 0 0 0-3-3z" />
          <path d="M19 10v2a7 7 0 0 1-14 0v-2" />
          <line x1="12" y1="19" x2="12" y2="22" />
        </svg>
      </button>
    </div>

    <div class="member-card__right">
      <div ref="splitRef" class="btn-split" :class="{ 'btn-split--pulsed': sendPulse }">
        <button
          class="btn-split__main"
          @click="handleAlertClick"
          :aria-label="props.isSelf ? 'Test self ding' : 'Send default alert'"
          :title="props.isSelf ? 'Play test ding' : 'Send default ding'"
        >
          <svg width="14" height="14" viewBox="0 0 24 24" stroke="currentColor" fill="none" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round">
            <path d="M18 8A6 6 0 0 0 6 8c0 7-3 9-3 9h18s-3-2-3-9" />
            <path d="M13.73 21a2 2 0 0 1-3.46 0" />
          </svg>
          <span>{{ props.isSelf ? "Test Self" : "Ding" }}</span>
        </button>
        <button
          class="btn-split__dropdown"
          :class="{ 'btn-split__dropdown--open': showDropdown }"
          @click.stop="showDropdown = !showDropdown"
          aria-label="Custom alerts"
          :aria-expanded="showDropdown"
          aria-haspopup="true"
        >
          <svg viewBox="0 0 24 24">
            <polyline points="6 9 12 15 18 9" />
          </svg>
        </button>

        <!-- Slide-down Custom Alerts Dropdown -->
        <transition name="dropdown">
          <div v-if="showDropdown" class="dropdown dropdown--down glass-strong" role="menu">
            <button
              v-for="alert in props.customAlerts"
              :key="alert.id"
              class="dropdown__item"
              @click="handleCustomAlertClick(alert.id)"
              role="menuitem"
            >
              <span>{{ alert.name }}</span>
              <svg width="14" height="14" viewBox="0 0 24 24" stroke="currentColor" fill="none" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <path d="M18 8A6 6 0 0 0 6 8c0 7-3 9-3 9h18s-3-2-3-9" />
                <path d="M13.73 21a2 2 0 0 1-3.46 0" />
              </svg>
            </button>
            <div v-if="!props.customAlerts || props.customAlerts.length === 0" class="dropdown__empty">
              No custom alerts yet
            </div>
            <div class="dropdown__divider"></div>
            <button
              class="dropdown__item dropdown__item--accent"
              @click="handleCreateNewClick"
              role="menuitem"
            >
              <span>+ Record New Alert</span>
            </button>
          </div>
        </transition>
      </div>
    </div>
  </div>
</template>

<style scoped>
.member-card--dropdown-open {
  z-index: 60;
}

.self-badge {
  display: inline-block;
  margin-left: 6px;
  background: var(--accent-primary);
  color: #ffffff;
  padding: 1px 6px;
  border-radius: var(--radius-pill);
  font-size: 9px;
  font-weight: 700;
  text-transform: uppercase;
  vertical-align: middle;
}

.role-badge {
  display: inline-block;
  margin-left: 5px;
  background: rgba(255, 255, 255, 0.12);
  color: rgba(255, 255, 255, 0.85);
  border: 1px solid rgba(255, 255, 255, 0.18);
  padding: 1px 6px;
  border-radius: var(--radius-pill);
  font-size: 9px;
  font-weight: 600;
  text-transform: uppercase;
  vertical-align: middle;
}

.btn-split--pulsed {
  transform: scale(0.95);
}

.btn-split {
  position: relative;
}

.dropdown--down {
  top: calc(100% + 6px);
  bottom: auto;
  right: 0;
  min-width: 180px;
  max-width: 220px;
  padding: 5px;
  z-index: 100;
}

.dropdown__empty {
  padding: 8px 12px;
  font-size: 12px;
  color: var(--text-muted);
  text-align: center;
}

.dropdown__item--accent {
  color: var(--accent-light);
  font-weight: 600;
}
</style>
