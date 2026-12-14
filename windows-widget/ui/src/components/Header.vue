<script setup lang="ts">
interface Props {
  houseName: string
  memberCount: number
  muted?: boolean
}

interface Emits {
  manageClick: []
  newAlertClick: []
  settingsClick: []
  unmuteClick: []
}

const props = defineProps<Props>()
const emit = defineEmits<Emits>()
</script>

<template>
  <header class="header glass" data-tauri-drag-region>
    <div class="header__title" data-tauri-drag-region>
      <span class="header__name" data-tauri-drag-region>Ding</span>
      <span class="header__tagline" data-tauri-drag-region>{{ props.houseName || "No House" }} • {{ props.memberCount }} member{{ props.memberCount !== 1 ? "s" : "" }}</span>
    </div>
    <div class="header__actions">
      <button
        v-if="props.muted"
        class="btn-icon header__muted-btn"
        @click="emit('unmuteClick')"
        aria-label="Muted - click to unmute"
        title="Muted (Click to unmute)"
      >
        <svg viewBox="0 0 24 24">
          <path d="M11 5L6 9H2v6h4l5 4V5z" />
          <line x1="23" y1="9" x2="17" y2="15" />
          <line x1="17" y1="9" x2="23" y2="15" />
        </svg>
      </button>
      <button
        class="btn btn--compact header__new-alert"
        @click="emit('newAlertClick')"
        aria-label="Record new custom alert"
        title="New Custom Alert"
      >
        + New Alert
      </button>
      <button
        class="btn-icon"
        @click="emit('manageClick')"
        aria-label="Manage house"
        title="Manage"
      >
        <svg viewBox="0 0 24 24">
          <path d="M12 20h9M16.5 3.5a2.121 2.121 0 0 1 3 3L7 19l-4 1 1-4L16.5 3.5z" />
        </svg>
      </button>
      <button
        class="btn-icon"
        @click="emit('settingsClick')"
        aria-label="Settings"
        title="Settings"
      >
        <svg viewBox="0 0 24 24">
          <circle cx="12" cy="12" r="3" />
          <path d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 0 1 0 2.83 2 2 0 0 1-2.83 0l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 0 1-2 2 2 2 0 0 1-2-2v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 0 1-2.83 0 2 2 0 0 1 0-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 0 1-2-2 2 2 0 0 1 2-2h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 0 1 0-2.83 2 2 0 0 1 2.83 0l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 0 1 2-2 2 2 0 0 1 2 2v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 0 1 2.83 0 2 2 0 0 1 0 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 0 1 2 2 2 2 0 0 1-2 2h-.09a1.65 1.65 0 0 0-1.51 1z" />
        </svg>
      </button>
    </div>
  </header>
</template>
