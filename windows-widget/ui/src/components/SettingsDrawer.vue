<script setup lang="ts">
import { ref, watch } from "vue"
import type { Peer, SavedHouseProfile, HouseRole, GlassStyleId } from "@/stores/house"

type AccentId = "blue" | "emerald" | "amber" | "violet"
type DensityId = "compact" | "comfort"

interface Props {
  volume: number
  autoPlay: boolean
  showNotifications: boolean
  alwaysOnTop: boolean
  muted: boolean
  launchOnStartup: boolean
  firewallAllowed: boolean
  isDevBuild: boolean
  houseName: string
  houseId: string | null
  selfRole: HouseRole
  canEditHouse: boolean
  savedHouses: SavedHouseProfile[]
  otherPeers: Peer[]
  pinnedQuickPeerId: string | null
  pin: string
  selfName: string
  glassBlur: number
  glassDarkness: number
  accentColor: AccentId
  cardDensity: DensityId
  glassStyle: GlassStyleId
}

interface Emits {
  close: []
  volumeChange: [volume: number]
  pinChange: [pin: string]
  nameChange: [name: string]
  houseNameChange: [houseName: string]
  appearanceChange: [patch: {
    glassBlur?: number
    glassDarkness?: number
    accentColor?: AccentId
    cardDensity?: DensityId
    glassStyle?: GlassStyleId
  }]
  behaviorChange: [patch: {
    autoPlay?: boolean
    showNotifications?: boolean
    alwaysOnTop?: boolean
    muted?: boolean
  }]
  setPinnedQuickPeer: [peerId: string | null]
  switchHouse: [houseId: string]
  addAnotherHouse: []
  forgetHouse: [houseId: string]
  showTutorial: []
  startupChange: [enabled: boolean]
  allowFirewall: []
  testSound: []
  refreshPeers: []
  leaveHouse: []
  quitApp: []
}

const props = defineProps<Props>()
const emit = defineEmits<Emits>()

const volume = ref(props.volume)
const autoPlay = ref(props.autoPlay)
const alwaysOnTop = ref(props.alwaysOnTop)
const muted = ref(props.muted)
const blur = ref(props.glassBlur)
const darkness = ref(props.glassDarkness)
const accent = ref<AccentId>(props.accentColor)
const density = ref<DensityId>(props.cardDensity)
const glassMode = ref<GlassStyleId>(props.glassStyle)
const pin = ref(props.pin)
const name = ref(props.selfName)
const houseNameInput = ref(props.houseName)
const showPin = ref(false)
const pinError = ref("")
const confirmLeave = ref(false)
const scanning = ref(false)
const fixingFirewall = ref(false)

const ACCENT_SWATCHES: Array<{ id: AccentId; label: string; color: string }> = [
  { id: "blue", label: "Blue", color: "#0a84ff" },
  { id: "emerald", label: "Emerald", color: "#30d158" },
  { id: "amber", label: "Amber", color: "#ff9f0a" },
  { id: "violet", label: "Violet", color: "#bf5af2" }
]

watch(() => props.volume, (v) => { volume.value = v })
watch(() => props.autoPlay, (v) => { autoPlay.value = v })
watch(() => props.alwaysOnTop, (v) => { alwaysOnTop.value = v })
watch(() => props.muted, (v) => { muted.value = v })
watch(() => props.glassBlur, (v) => { blur.value = v })
watch(() => props.glassDarkness, (v) => { darkness.value = v })
watch(() => props.accentColor, (v) => { accent.value = v })
watch(() => props.cardDensity, (v) => { density.value = v })
watch(() => props.glassStyle, (v) => { glassMode.value = v })
watch(() => props.pin, (v) => { pin.value = v })
watch(() => props.selfName, (v) => { name.value = v })
watch(() => props.houseName, (v) => { houseNameInput.value = v })

watch(volume, (v) => emit("volumeChange", Number(v)))
watch(pin, (v) => {
  const digits = v.replace(/\D/g, "").slice(0, 4)
  if (digits !== v) {
    pin.value = digits
    return
  }
  if (digits.length === 4 || digits.length === 0) {
    pinError.value = ""
    if (digits.length === 4) emit("pinChange", digits)
  } else {
    pinError.value = "PIN must be 4 digits"
  }
})
watch(name, (v) => emit("nameChange", v))

function onBlurInput(e: Event) {
  const val = Number((e.target as HTMLInputElement).value)
  blur.value = val
  emit("appearanceChange", { glassBlur: val })
}

function onDarknessInput(e: Event) {
  const val = Number((e.target as HTMLInputElement).value)
  darkness.value = val
  emit("appearanceChange", { glassDarkness: val })
}

function selectAccent(id: AccentId) {
  accent.value = id
  emit("appearanceChange", { accentColor: id })
}

function selectDensity(d: DensityId) {
  density.value = d
  emit("appearanceChange", { cardDensity: d })
}

function selectGlassMode(mode: GlassStyleId) {
  glassMode.value = mode
  emit("appearanceChange", { glassStyle: mode })
}

function generatePin() {
  pin.value = Math.floor(1000 + Math.random() * 9000).toString()
}

function toggleAlwaysOnTop() {
  alwaysOnTop.value = !alwaysOnTop.value
  emit("behaviorChange", { alwaysOnTop: alwaysOnTop.value })
}

function toggleStartup() {
  emit("startupChange", !props.launchOnStartup)
}

function handleAllowFirewall() {
  fixingFirewall.value = true
  emit("allowFirewall")
  setTimeout(() => {
    fixingFirewall.value = false
  }, 2200)
}

function toggleMuted() {
  muted.value = !muted.value
  emit("behaviorChange", { muted: muted.value })
}

function toggleAutoPlay() {
  autoPlay.value = !autoPlay.value
  emit("behaviorChange", { autoPlay: autoPlay.value })
}

function saveHouseName() {
  const trimmed = houseNameInput.value.trim()
  if (trimmed && trimmed !== props.houseName) {
    emit("houseNameChange", trimmed)
  }
}

function handleScanNetwork() {
  scanning.value = true
  emit("refreshPeers")
  setTimeout(() => {
    scanning.value = false
  }, 1900)
}

function handleConfirmLeave() {
  confirmLeave.value = false
  emit("leaveHouse")
}
</script>

<template>
  <div class="drawer animate-scale-in-spring">
    <div class="drawer__header" data-tauri-drag-region>
      <h2 class="drawer__title" data-tauri-drag-region>Settings</h2>
      <button class="drawer__close" @click="emit('close')" aria-label="Close">
        <svg width="18" height="18" viewBox="0 0 24 24" stroke="currentColor" fill="none" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
          <line x1="18" y1="6" x2="6" y2="18" />
          <line x1="6" y1="6" x2="18" y2="18" />
        </svg>
      </button>
    </div>

    <div class="drawer__content">
      <!-- Liquid Glass Appearance -->
      <div class="drawer__section">
        <h3 class="drawer__section-title">Liquid Glass Appearance</h3>
        <div class="settings-card">
          <div class="slider-row">
            <div class="slider-row__header">
              <span>Glass Blur Intensity</span>
              <span class="slider-row__val">{{ blur }}px</span>
            </div>
            <input
              type="range"
              class="glass-slider"
              :value="blur"
              min="0"
              max="40"
              step="1"
              @input="onBlurInput"
            />
          </div>

          <div class="slider-row">
            <div class="slider-row__header">
              <span>Glass Tint &amp; Darkness</span>
              <span class="slider-row__val">{{ Math.round(darkness * 100) }}%</span>
            </div>
            <input
              type="range"
              class="glass-slider"
              :value="darkness"
              min="0.15"
              max="0.92"
              step="0.02"
              @input="onDarknessInput"
            />
          </div>

          <div class="form-group">
            <label class="form-label">Glass Surface Style</label>
            <div class="glass-style-grid">
              <button
                type="button"
                class="glass-style-option glass-style-option--frosted"
                :class="{ 'glass-style-option--active': glassMode === 'frosted' }"
                @click="selectGlassMode('frosted')"
              >
                <span class="glass-style-option__title">Frosted Dark</span>
                <span class="glass-style-option__sub">Smoked dark glass</span>
              </button>
              <button
                type="button"
                class="glass-style-option glass-style-option--clear"
                :class="{ 'glass-style-option--active': glassMode === 'clear_glow' }"
                @click="selectGlassMode('clear_glow')"
              >
                <span class="glass-style-option__title">Clear Glow Rim</span>
                <span class="glass-style-option__sub">Transparent + reflection</span>
              </button>
            </div>
          </div>

          <div class="form-group">
            <label class="form-label">Accent Color</label>
            <div class="accent-swatches">
              <button
                v-for="sw in ACCENT_SWATCHES"
                :key="sw.id"
                type="button"
                class="accent-swatch"
                :class="{ 'accent-swatch--active': accent === sw.id }"
                @click="selectAccent(sw.id)"
              >
                <span class="accent-swatch__dot" :style="{ background: sw.color }"></span>
                <span class="accent-swatch__label">{{ sw.label }}</span>
              </button>
            </div>
          </div>

          <div class="form-group">
            <label class="form-label">Card Density</label>
            <div class="segmented-toggle" role="group" aria-label="Card density">
              <button
                type="button"
                class="segmented-toggle__btn"
                :class="{ 'segmented-toggle__btn--active': density === 'compact' }"
                @click="selectDensity('compact')"
              >
                Compact
              </button>
              <button
                type="button"
                class="segmented-toggle__btn"
                :class="{ 'segmented-toggle__btn--active': density === 'comfort' }"
                @click="selectDensity('comfort')"
              >
                Comfort
              </button>
            </div>
          </div>
        </div>
      </div>

      <!-- Audio -->
      <div class="drawer__section">
        <h3 class="drawer__section-title">Audio &amp; Playback</h3>
        <div class="settings-card">
          <div class="slider-row">
            <div class="slider-row__header">
              <span>Speaker Volume</span>
              <div style="display: flex; align-items: center; gap: 8px;">
                <span class="slider-row__val">{{ Math.round(volume * 100) }}%</span>
                <button
                  type="button"
                  class="btn btn--compact"
                  @click="emit('testSound')"
                  style="padding: 3px 9px; font-size: 11px;"
                >
                  Test Chime
                </button>
              </div>
            </div>
            <input
              type="range"
              class="glass-slider"
              v-model.number="volume"
              min="0"
              max="1"
              step="0.05"
            />
          </div>

          <div class="toggle-row" @click="toggleMuted" role="switch" :aria-checked="muted" tabindex="0" @keydown.enter.prevent="toggleMuted" @keydown.space.prevent="toggleMuted">
            <div class="toggle-row__info">
              <span class="toggle-row__title">Mute / Do Not Disturb</span>
              <span class="toggle-row__desc">Silence incoming alert audio on this PC</span>
            </div>
            <span class="glass-switch" :class="{ 'glass-switch--on': muted }">
              <span class="glass-switch__thumb"></span>
            </span>
          </div>

          <div class="toggle-row" @click="toggleAutoPlay" role="switch" :aria-checked="autoPlay" tabindex="0" @keydown.enter.prevent="toggleAutoPlay" @keydown.space.prevent="toggleAutoPlay">
            <div class="toggle-row__info">
              <span class="toggle-row__title">Auto-Play Incoming</span>
              <span class="toggle-row__desc">Play voice &amp; sound alerts immediately</span>
            </div>
            <span class="glass-switch" :class="{ 'glass-switch--on': autoPlay }">
              <span class="glass-switch__thumb"></span>
            </span>
          </div>
        </div>
      </div>

      <!-- Direct Ding Button Target -->
      <div class="drawer__section">
        <h3 class="drawer__section-title">Direct Ding Button Target</h3>
        <div class="settings-card">
          <span class="toggle-row__desc" style="margin-bottom: 6px; display: block;">
            Choose who the Direct Ding square button rings. If left on Auto, it picks whoever you alert most.
          </span>
          <div class="quick-chip-row">
            <button
              type="button"
              class="btn btn--compact"
              :class="{ 'btn--primary': props.pinnedQuickPeerId === null }"
              @click="emit('setPinnedQuickPeer', null)"
            >
              Auto (Most Dinged)
            </button>
            <button
              v-for="p in props.otherPeers"
              :key="p.peerId"
              type="button"
              class="btn btn--compact"
              :class="{ 'btn--primary': props.pinnedQuickPeerId === p.peerId }"
              @click="emit('setPinnedQuickPeer', p.peerId)"
            >
              {{ p.peerName }}
            </button>
          </div>
        </div>
      </div>

      <!-- Widget Window & Startup Behavior -->
      <div class="drawer__section">
        <h3 class="drawer__section-title">Window &amp; Startup</h3>
        <div class="settings-card">
          <div class="toggle-row" style="padding-top: 0; border-top: none;" @click="toggleAlwaysOnTop" role="switch" :aria-checked="alwaysOnTop" tabindex="0" @keydown.enter.prevent="toggleAlwaysOnTop" @keydown.space.prevent="toggleAlwaysOnTop">
            <div class="toggle-row__info">
              <span class="toggle-row__title">Always on Top</span>
              <span class="toggle-row__desc">Keep widget floating above other windows</span>
            </div>
            <span class="glass-switch" :class="{ 'glass-switch--on': alwaysOnTop }">
              <span class="glass-switch__thumb"></span>
            </span>
          </div>

          <div class="toggle-row" @click="toggleStartup" role="switch" :aria-checked="props.launchOnStartup" tabindex="0" @keydown.enter.prevent="toggleStartup" @keydown.space.prevent="toggleStartup">
            <div class="toggle-row__info">
              <span class="toggle-row__title">Launch on Startup</span>
              <span class="toggle-row__desc">Auto-start silently on Windows sign-in (no UAC)</span>
            </div>
            <span class="glass-switch" :class="{ 'glass-switch--on': props.launchOnStartup }">
              <span class="glass-switch__thumb"></span>
            </span>
          </div>

          <div class="toggle-row" style="cursor: default;">
            <div class="toggle-row__info">
              <span class="toggle-row__title">Windows Firewall</span>
              <span class="toggle-row__desc">
                {{
                  props.firewallAllowed
                    ? "Allowed across Private & Public networks"
                    : "Allow once to stop firewall prompts on login"
                }}
              </span>
            </div>
            <button
              type="button"
              class="btn btn--compact"
              :disabled="fixingFirewall"
              @click="handleAllowFirewall"
              style="font-size: 11px; padding: 0 10px;"
            >
              {{
                fixingFirewall
                  ? "Allowing..."
                  : (props.firewallAllowed ? "Allowed" : "Allow Now")
              }}
            </button>
          </div>

          <div class="toggle-row" style="cursor: default;">
            <div class="toggle-row__info">
              <span class="toggle-row__title">Exit Widget Completely</span>
              <span class="toggle-row__desc">Stop background audio service &amp; close tray icon</span>
            </div>
            <button
              type="button"
              class="btn btn--danger-ghost btn--compact"
              @click="emit('quitApp')"
              style="font-size: 11px; padding: 0 12px;"
            >
              Quit Widget
            </button>
          </div>
        </div>
      </div>

      <!-- Household Identity & Permissions -->
      <div class="drawer__section">
        <div style="display: flex; align-items: center; justify-content: space-between;">
          <h3 class="drawer__section-title">House Identity &amp; Access</h3>
          <span class="role-pill">{{ props.selfRole.toUpperCase() }}</span>
        </div>
        <div class="settings-card">
          <span v-if="!props.canEditHouse" class="toggle-row__desc" style="margin-bottom: 4px; display: block;">
            Only the House Owner or Admins can edit House Name &amp; PIN.
          </span>
          <div class="form-group">
            <label class="form-label">House Name (keeps everyone online)</label>
            <div class="form-pin-row">
              <input
                type="text"
                v-model="houseNameInput"
                class="form-input"
                :disabled="!props.canEditHouse"
                placeholder="Household name"
                maxlength="30"
                @keydown.enter="saveHouseName"
                @blur="saveHouseName"
              />
              <button
                v-if="props.canEditHouse"
                type="button"
                class="btn btn--compact"
                :disabled="!houseNameInput.trim() || houseNameInput.trim() === props.houseName"
                @click="saveHouseName"
              >
                Save
              </button>
            </div>
          </div>

          <div class="form-group">
            <label class="form-label">Your Device Name</label>
            <input
              type="text"
              v-model="name"
              class="form-input"
              placeholder="Enter your name"
              maxlength="30"
            />
          </div>

          <div v-if="props.canEditHouse" class="form-group">
            <label class="form-label">4-Digit House PIN</label>
            <div class="form-pin-row">
              <input
                :type="showPin ? 'text' : 'password'"
                v-model="pin"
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
                class="btn btn--compact"
                @click="generatePin"
              >
                Generate
              </button>
            </div>
            <p v-if="pinError" class="form-error" style="text-align: left;">{{ pinError }}</p>
          </div>

          <div class="settings-actions-row">
            <button
              type="button"
              class="btn btn--compact"
              :disabled="scanning"
              @click="handleScanNetwork"
              style="flex: 1;"
            >
              {{ scanning ? "Scanning LAN..." : "Scan Household LAN" }}
            </button>
            <button
              type="button"
              class="btn btn--compact"
              @click="emit('close'); emit('showTutorial')"
              style="flex: 1;"
            >
              Quick Guide
            </button>
          </div>
        </div>
      </div>

      <!-- Saved Houses (Max 3) -->
      <div class="drawer__section">
        <h3 class="drawer__section-title">Saved Houses ({{ props.savedHouses.length }}/3)</h3>
        <div class="settings-card">
          <div
            v-for="h in props.savedHouses"
            :key="h.houseId"
            class="saved-house-row"
            :class="{ 'saved-house-row--active': h.houseId === props.houseId }"
          >
            <div class="toggle-row__info">
              <span class="toggle-row__title">{{ h.houseName }}</span>
              <span class="toggle-row__desc">
                {{ h.houseId === props.houseId ? "Currently Active" : `${h.memberCount} members` }}
              </span>
            </div>
            <div v-if="h.houseId !== props.houseId" style="display: flex; gap: 6px;">
              <button type="button" class="btn btn--compact" @click="emit('switchHouse', h.houseId)">Switch</button>
              <button type="button" class="btn btn--danger-ghost btn--compact" @click="emit('forgetHouse', h.houseId)">Forget</button>
            </div>
          </div>
          <button
            type="button"
            class="btn btn--compact"
            @click="emit('addAnotherHouse')"
            style="width: 100%; margin-top: 6px;"
          >
            + Join / Create Another House
          </button>
        </div>
      </div>

      <!-- Leave House -->
      <div class="drawer__section">
        <h3 class="drawer__section-title">House Membership</h3>
        <div class="settings-card">
          <div v-if="!confirmLeave" style="display: flex; align-items: center; justify-content: space-between; gap: 10px;">
            <div class="toggle-row__info">
              <span class="toggle-row__title">Leave "{{ props.houseName || 'House' }}"</span>
              <span class="toggle-row__desc">Return to setup to join or create a house</span>
            </div>
            <button
              type="button"
              class="btn btn--danger-ghost btn--compact"
              @click="confirmLeave = true"
            >
              Leave
            </button>
          </div>
          <div v-else class="confirm-box">
            <span class="confirm-box__text">Leave this household on this PC?</span>
            <div class="confirm-box__actions">
              <button type="button" class="btn btn--compact" @click="confirmLeave = false">Cancel</button>
              <button type="button" class="btn btn--danger btn--compact" @click="handleConfirmLeave">Leave House</button>
            </div>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>
