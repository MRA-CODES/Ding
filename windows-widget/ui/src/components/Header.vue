<script setup lang="ts">
import { ref, onMounted, onUnmounted } from "vue"
import type { SavedHouseProfile } from "@/stores/house"

interface Props {
  houseName: string
  houseId: string | null
  memberCount: number
  onlineCount: number
  savedHouses: SavedHouseProfile[]
  muted?: boolean
}

interface Emits {
  manageClick: []
  newAlertClick: []
  settingsClick: []
  unmuteClick: []
  switchHouse: [houseId: string]
  addAnotherHouse: []
  forgetHouse: [houseId: string]
}

const props = defineProps<Props>()
const emit = defineEmits<Emits>()

const showSwitcher = ref(false)
const switcherRef = ref<HTMLElement | null>(null)
const clockTime = ref("")
const clockDateDay = ref("")

function updateClock() {
  const now = new Date()
  let hours = now.getHours()
  const ampm = hours >= 12 ? "PM" : "AM"
  hours = hours % 12 || 12
  const mins = now.getMinutes().toString().padStart(2, "0")
  clockTime.value = `${hours.toString().padStart(2, "0")}:${mins} ${ampm}`

  const dd = now.getDate().toString().padStart(2, "0")
  const mm = (now.getMonth() + 1).toString().padStart(2, "0")
  const yyyy = now.getFullYear().toString()
  const day = now.toLocaleDateString("en-US", { weekday: "short" })
  clockDateDay.value = `${dd}/${mm}/${yyyy} • ${day}`
}

let clockTimer: ReturnType<typeof setInterval> | null = null

function onDocClick(e: MouseEvent) {
  if (showSwitcher.value && switcherRef.value && !switcherRef.value.contains(e.target as Node)) {
    showSwitcher.value = false
  }
}

onMounted(() => {
  updateClock()
  clockTimer = setInterval(updateClock, 15000)
  document.addEventListener("click", onDocClick)
})

onUnmounted(() => {
  if (clockTimer) clearInterval(clockTimer)
  document.removeEventListener("click", onDocClick)
})

function pickHouse(id: string) {
  showSwitcher.value = false
  if (id !== props.houseId) {
    emit("switchHouse", id)
  }
}
</script>

<template>
  <header class="upper-info-card glass" data-tauri-drag-region>
    <!-- Line 1: Larger 12-Hour Clock -->
    <div class="clock-strip" data-tauri-drag-region>
      <span class="clock-strip__time" data-tauri-drag-region>{{ clockTime }}</span>
    </div>

    <!-- Line 2: Proper Date Format (dd/MM/yyyy • EEE) -->
    <div class="clock-strip__date" data-tauri-drag-region>{{ clockDateDay }}</div>

    <!-- Line 3: Ding • HouseName X/Y Switcher + Quick Action Icons -->
    <div class="header__bottom-row" data-tauri-drag-region>
      <div class="header__left" ref="switcherRef" data-tour="house-switcher">
        <button
          type="button"
          class="house-switcher-pill"
          @click.stop="showSwitcher = !showSwitcher"
          title="Switch remembered houses (max 3)"
        >
          <span class="house-switcher-pill__dot"></span>
          <span class="house-switcher-pill__name">Ding • {{ props.houseName || "Home" }}</span>
          <span class="house-switcher-pill__count">{{ props.onlineCount }}/{{ props.memberCount }}</span>
        </button>

        <div v-if="showSwitcher" class="house-popover glass-strong" @click.stop>
          <div class="house-popover__title">Switch House ({{ props.savedHouses.length }}/3)</div>
          <div
            v-for="h in props.savedHouses"
            :key="h.houseId"
            class="house-popover__item"
            :class="{ 'house-popover__item--active': h.houseId === props.houseId }"
            @click="pickHouse(h.houseId)"
          >
            <div class="house-popover__info">
              <span class="house-popover__name">{{ h.houseName }}</span>
              <span class="house-popover__meta">{{ h.memberCount }} members</span>
            </div>
            <span v-if="h.houseId === props.houseId" class="house-popover__active-dot">Active</span>
            <button
              v-else
              type="button"
              class="house-popover__forget"
              @click.stop="emit('forgetHouse', h.houseId)"
              title="Forget house"
            >
              ×
            </button>
          </div>
          <button
            type="button"
            class="house-popover__add"
            @click="showSwitcher = false; emit('addAnotherHouse')"
          >
            + Join / Create House
          </button>
        </div>
      </div>

      <div class="header__actions">
        <button
          v-if="props.muted"
          type="button"
          class="btn-icon btn-icon--sm header__muted-btn"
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
          type="button"
          class="btn-icon btn-icon--sm"
          @click="emit('newAlertClick')"
          aria-label="Record new custom alert"
          title="New Custom Alert"
        >
          <svg viewBox="0 0 24 24">
            <line x1="12" y1="5" x2="12" y2="19" />
            <line x1="5" y1="12" x2="19" y2="12" />
          </svg>
        </button>
        <button
          type="button"
          class="btn-icon btn-icon--sm"
          @click="emit('manageClick')"
          aria-label="Manage house"
          title="Manage"
        >
          <svg viewBox="0 0 24 24">
            <path d="M12 20h9M16.5 3.5a2.121 2.121 0 0 1 3 3L7 19l-4 1 1-4L16.5 3.5z" />
          </svg>
        </button>
        <button
          type="button"
          class="btn-icon btn-icon--sm"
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
    </div>
  </header>
</template>
