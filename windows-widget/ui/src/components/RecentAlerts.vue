<script setup lang="ts">
interface Alert {
  id: string
  senderId: string
  senderName: string
  type: "voice" | "sound" | "urgent"
  label: string
  timestamp: string
  audioData?: string
}

interface Props {
  alerts: Alert[]
}

interface Emits {
  replay: [alert: Alert]
}

const props = defineProps<Props>()
const emit = defineEmits<Emits>()

function formatTime(timestamp: string): string {
  const date = new Date(timestamp)
  return date.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" })
}

function handleReplay(alert: Alert) {
  emit("replay", alert)
}
</script>

<template>
  <div class="recent-alerts animate-slide-up" role="region" aria-label="Recent alerts">
    <div v-if="props.alerts.length === 0" class="recent-alerts__empty">
      <svg width="13" height="13" viewBox="0 0 24 24" stroke="currentColor" fill="none" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
        <path d="M18 8A6 6 0 0 0 6 8c0 7-3 9-3 9h18s-3-2-3-9" />
        <path d="M13.73 21a2 2 0 0 1-3.46 0" />
      </svg>
      <span>No recent alerts yet</span>
    </div>
    <div
      v-for="alert in props.alerts.slice(0, 2)"
      :key="alert.id"
      class="recent-alert"
    >
      <div
        class="recent-alert__icon"
        :class="alert.type === 'voice' ? 'recent-alert__icon--voice' : 'recent-alert__icon--sound'"
      >
        <svg width="12" height="12" viewBox="0 0 24 24" stroke="currentColor" fill="none" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round">
          <path v-if="alert.type === 'voice'" d="M12 2a3 3 0 0 0-3 3v7a3 3 0 0 0 6 0V5a3 3 0 0 0-3-3zM19 10v2a7 7 0 0 1-14 0v-2" />
          <path v-else d="M18 8A6 6 0 0 0 6 8c0 7-3 9-3 9h18s-3-2-3-9M13.73 21a2 2 0 0 1-3.46 0" />
        </svg>
      </div>
      <div class="recent-alert__info">
        <span class="recent-alert__sender">{{ alert.senderName }}</span>
        <span class="recent-alert__label">{{ alert.label }}</span>
      </div>
      <span class="recent-alert__time">{{ formatTime(alert.timestamp) }}</span>
      <button
        class="recent-alert__replay"
        @click="handleReplay(alert)"
        aria-label="Replay alert"
        title="Replay"
      >
        <svg viewBox="0 0 24 24">
          <polygon points="5 3 19 12 5 21 5 3" />
        </svg>
      </button>
    </div>
  </div>
</template>
