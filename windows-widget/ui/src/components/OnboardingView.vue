<script setup lang="ts">
import { ref, onMounted } from "vue"
import { invoke } from "@tauri-apps/api/core"

interface DiscoveredDevice {
  peerId: string
  peerName: string
  peerType: string
  houseName?: string
}

interface Props {
  loading?: boolean
  errorMessage?: string | null
}

interface Emits {
  createHouse: [{ name: string; pin: string; deviceName: string }]
  joinHouse: [{ pin: string; deviceName: string }]
}

const props = withDefaults(defineProps<Props>(), {
  loading: false,
  errorMessage: null
})
const emit = defineEmits<Emits>()

const step = ref<"scan" | "create" | "join">("scan")
const wifiName = ref("Checking LAN...")
const wifiStatus = ref("Scanning for household devices...")
const houseName = ref("")
const pin = ref("")
const deviceName = ref("")
const showPin = ref(false)
const localError = ref<string | null>(null)
const discoveredDevices = ref<DiscoveredDevice[]>([])

function normalizeDiscovered(raw: any): DiscoveredDevice {
  return {
    peerId: raw.peerId ?? raw.peer_id ?? "",
    peerName: raw.peerName ?? raw.peer_name ?? "Household Device",
    peerType: raw.peerType ?? raw.peer_type ?? "unknown",
    houseName: raw.houseName ?? raw.house_name
  }
}

async function scanWifi() {
  localError.value = null
  step.value = "scan"
  try {
    const result = await invoke<any>("scan_wifi")
    wifiName.value = result?.ssid || "Local Network"
    wifiStatus.value = "Connected to Wi-Fi"

    const peers = await invoke<any[]>("discover_peers", { timeoutMs: 2000 })
    if (peers && peers.length > 0) {
      discoveredDevices.value = peers.map(normalizeDiscovered)
      step.value = "join"
    } else {
      discoveredDevices.value = []
      step.value = "create"
    }
  } catch (e) {
    wifiStatus.value = "Ready on local network"
    step.value = "create"
  }
}

function sanitizePin(e: Event) {
  const input = e.target as HTMLInputElement
  pin.value = input.value.replace(/\D/g, "").slice(0, 4)
}

function handleCreate() {
  localError.value = null
  const trimmedHouse = houseName.value.trim()
  const trimmedDevice = deviceName.value.trim()
  const cleanPin = pin.value.replace(/\D/g, "")

  if (!trimmedHouse) {
    localError.value = "Enter a house name."
    return
  }
  if (cleanPin.length !== 4) {
    localError.value = "Enter a 4-digit PIN."
    return
  }
  if (!trimmedDevice) {
    localError.value = "Enter your device name."
    return
  }

  emit("createHouse", {
    name: trimmedHouse,
    pin: cleanPin,
    deviceName: trimmedDevice
  })
}

function handleJoin() {
  localError.value = null
  const trimmedDevice = deviceName.value.trim()
  const cleanPin = pin.value.replace(/\D/g, "")

  if (cleanPin.length !== 4) {
    localError.value = "Enter the 4-digit house PIN."
    return
  }
  if (!trimmedDevice) {
    localError.value = "Enter your device name."
    return
  }

  emit("joinHouse", {
    pin: cleanPin,
    deviceName: trimmedDevice
  })
}

function generatePin() {
  pin.value = Math.floor(1000 + Math.random() * 9000).toString()
  localError.value = null
}

onMounted(() => {
  scanWifi()
})
</script>

<template>
  <div class="onboarding animate-scale-in-spring" data-tauri-drag-region>
    <!-- Draggable top bar -->
    <div class="onboarding__drag-bar" data-tauri-drag-region>
      <span class="onboarding__brand" data-tauri-drag-region>Ding</span>
      <button
        v-if="step !== 'scan'"
        type="button"
        class="btn btn--ghost onboarding__switch-btn"
        @click="step = step === 'create' ? 'join' : 'create'; localError = null"
      >
        {{ step === "create" ? "Join Existing" : "Create New" }}
      </button>
    </div>

    <!-- Scan Step -->
    <div v-if="step === 'scan'" class="onboarding__body" data-tauri-drag-region>
      <div class="onboarding__icon" data-tauri-drag-region>
        <svg viewBox="0 0 24 24" stroke="currentColor" fill="none" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" style="pointer-events: none;">
          <path d="M5 12.55a11 11 0 0 1 14.08 0" />
          <path d="M1.42 9a16 16 0 0 1 21.16 0" />
          <path d="M8.53 16.11a6 6 0 0 1 6.95 0" />
          <line x1="12" y1="20" x2="12.01" y2="20" />
        </svg>
      </div>
      <h2 class="onboarding__title" data-tauri-drag-region>Scanning Wi-Fi</h2>
      <p class="onboarding__subtitle" data-tauri-drag-region>{{ wifiStatus }}</p>
      <div class="onboarding__wifi" data-tauri-drag-region>
        <div class="onboarding__wifi-name" data-tauri-drag-region>{{ wifiName }}</div>
        <div class="onboarding__wifi-status" data-tauri-drag-region>Detecting other devices...</div>
      </div>
      <button type="button" class="btn" @click="step = 'create'">
        Skip &amp; Create House
      </button>
    </div>

    <!-- Create House Step -->
    <div v-if="step === 'create'" class="onboarding__body" data-tauri-drag-region>
      <div class="onboarding__header-compact" data-tauri-drag-region>
        <div class="onboarding__icon onboarding__icon--sm" data-tauri-drag-region>
          <svg viewBox="0 0 24 24" stroke="currentColor" fill="none" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" style="pointer-events: none;">
            <path d="M3 9l9-7 9 7v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z" />
            <polyline points="9 22 9 12 15 12 15 22" />
          </svg>
        </div>
        <h2 class="onboarding__title" data-tauri-drag-region>Create Your House</h2>
        <p class="onboarding__subtitle" data-tauri-drag-region>Set up a household network on {{ wifiName }}.</p>
      </div>

      <form class="onboarding__form" @submit.prevent="handleCreate" novalidate>
        <div class="form-group">
          <label class="form-label">House Name</label>
          <input
            type="text"
            v-model="houseName"
            class="form-input"
            placeholder="e.g., Smith Family"
            maxlength="30"
          />
        </div>
        <div class="form-group">
          <label class="form-label">4-Digit PIN</label>
          <div class="form-pin-row">
            <input
              :type="showPin ? 'text' : 'password'"
              :value="pin"
              @input="sanitizePin"
              class="form-input form-input--pin"
              maxlength="4"
              placeholder="••••"
              inputmode="numeric"
            />
            <button
              type="button"
              class="btn-icon"
              @click="showPin = !showPin"
              :aria-label="showPin ? 'Hide PIN' : 'Show PIN'"
            >
              <svg width="16" height="16" viewBox="0 0 24 24" stroke="currentColor" fill="none" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <path v-if="showPin" d="M17.94 17.94A10.07 10.07 0 0 1 12 20c-7 0-11-8-11-8a18.45 18.45 0 0 1 5.06-5.94M9.9 4.24A9.12 9.12 0 0 1 12 4c7 0 11 8 11 8a18.5 18.5 0 0 1-2.16 3.19m-6.72-1.07a3 3 0 1 1-4.24-4.24" />
                <path v-else d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z" />
                <circle v-if="!showPin" cx="12" cy="12" r="3" />
                <line v-if="showPin" x1="1" y1="1" x2="23" y2="23" />
              </svg>
            </button>
            <button
              type="button"
              class="btn"
              @click="generatePin"
              style="padding: 0 12px; font-size: 12px; height: 34px;"
            >
              Generate
            </button>
          </div>
        </div>
        <div class="form-group">
          <label class="form-label">Your Device Name</label>
          <input
            type="text"
            v-model="deviceName"
            class="form-input"
            placeholder="e.g., John's PC"
            maxlength="30"
          />
        </div>

        <p v-if="localError || props.errorMessage" class="form-error">
          {{ localError || props.errorMessage }}
        </p>

        <button
          type="submit"
          class="btn btn--primary onboarding__btn"
          :disabled="props.loading"
        >
          {{ props.loading ? "Creating..." : "Create House" }}
        </button>
      </form>
    </div>

    <!-- Join House Step -->
    <div v-if="step === 'join'" class="onboarding__body" data-tauri-drag-region>
      <div class="onboarding__header-compact" data-tauri-drag-region>
        <div class="onboarding__icon onboarding__icon--sm onboarding__icon--join" data-tauri-drag-region>
          <svg viewBox="0 0 24 24" stroke="currentColor" fill="none" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" style="pointer-events: none;">
            <path d="M22 11.08V12a10 10 0 1 1-5.93-9.14" />
            <polyline points="22 4 12 14.01 9 11.01" />
          </svg>
        </div>
        <h2 class="onboarding__title" data-tauri-drag-region>Join Existing House</h2>
        <p class="onboarding__subtitle" data-tauri-drag-region>
          Found {{ discoveredDevices.length }} device{{ discoveredDevices.length !== 1 ? "s" : "" }} on this network.
        </p>
      </div>

      <div v-if="discoveredDevices.length > 0" class="onboarding__devices">
        <div v-for="device in discoveredDevices" :key="device.peerId" class="device-item">
          <div class="device-item__info">
            <span class="device-item__name">{{ device.peerName }}</span>
            <span class="device-item__type">{{ device.houseName ? `${device.houseName} • ` : "" }}{{ device.peerType }}</span>
          </div>
          <span class="member-card__status member-card__status--online"></span>
        </div>
      </div>
      <div v-else class="onboarding__rescan">
        <button type="button" class="btn" @click="scanWifi">Rescan Network</button>
      </div>

      <form class="onboarding__form" @submit.prevent="handleJoin" novalidate>
        <div class="form-group">
          <label class="form-label">4-Digit PIN</label>
          <div class="form-pin-row">
            <input
              :type="showPin ? 'text' : 'password'"
              :value="pin"
              @input="sanitizePin"
              class="form-input form-input--pin"
              maxlength="4"
              placeholder="••••"
              inputmode="numeric"
            />
            <button
              type="button"
              class="btn-icon"
              @click="showPin = !showPin"
              :aria-label="showPin ? 'Hide PIN' : 'Show PIN'"
            >
              <svg width="16" height="16" viewBox="0 0 24 24" stroke="currentColor" fill="none" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <path v-if="showPin" d="M17.94 17.94A10.07 10.07 0 0 1 12 20c-7 0-11-8-11-8a18.45 18.45 0 0 1 5.06-5.94M9.9 4.24A9.12 9.12 0 0 1 12 4c7 0 11 8 11 8a18.5 18.5 0 0 1-2.16 3.19m-6.72-1.07a3 3 0 1 1-4.24-4.24" />
                <path v-else d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z" />
                <circle v-if="!showPin" cx="12" cy="12" r="3" />
                <line v-if="showPin" x1="1" y1="1" x2="23" y2="23" />
              </svg>
            </button>
          </div>
        </div>
        <div class="form-group">
          <label class="form-label">Your Device Name</label>
          <input
            type="text"
            v-model="deviceName"
            class="form-input"
            placeholder="e.g., Jane's PC"
            maxlength="30"
          />
        </div>

        <p v-if="localError || props.errorMessage" class="form-error">
          {{ localError || props.errorMessage }}
        </p>

        <button
          type="submit"
          class="btn btn--primary onboarding__btn"
          :disabled="props.loading"
        >
          {{ props.loading ? "Joining..." : "Join House" }}
        </button>
      </form>
    </div>
  </div>
</template>
