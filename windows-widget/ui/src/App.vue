<script setup lang="ts">
import { ref, computed, onMounted, onUnmounted } from "vue"
import { useHouseStore, ACCENT_PALETTE } from "@/stores/house"
import { invoke } from "@tauri-apps/api/core"
import { listen } from "@tauri-apps/api/event"
import { getCurrentWindow } from "@tauri-apps/api/window"
import Header from "@/components/Header.vue"
import MemberCard from "@/components/MemberCard.vue"
import RecentAlerts from "@/components/RecentAlerts.vue"
import ManageDrawer from "@/components/ManageDrawer.vue"
import SettingsDrawer from "@/components/SettingsDrawer.vue"
import OnboardingView from "@/components/OnboardingView.vue"

const houseStore = useHouseStore()

// Drawer state
const activeDrawer = ref<"manage" | "settings" | null>(null)
const manageInitialTab = ref<"members" | "alerts" | "history">("members")

let unlistenResized: (() => void) | null = null
let unlistenResizeEvent: (() => void) | null = null
let saveSizeTimer: ReturnType<typeof setTimeout> | null = null

const themeVars = computed(() => {
  const p = ACCENT_PALETTE[houseStore.accentColor] || ACCENT_PALETTE.blue
  return {
    "--user-blur": `${houseStore.glassBlur}px`,
    "--user-darkness": `${houseStore.glassDarkness}`,
    "--accent-primary": p.primary,
    "--accent-light": p.light,
    "--accent-deep": p.deep,
    "--accent-glow": p.glow
  }
})

async function init() {
  await houseStore.initialize()

  try {
    const appWindow = getCurrentWindow()
    unlistenResized = await appWindow.onResized(({ payload }) => {
      if (saveSizeTimer) clearTimeout(saveSizeTimer)
      saveSizeTimer = setTimeout(() => {
        const scale = window.devicePixelRatio || 1
        const logicalW = Math.round(payload.width / scale)
        const logicalH = Math.round(payload.height / scale)
        invoke("save_window_size", { width: logicalW, height: logicalH }).catch(console.error)
      }, 250)
    })
  } catch (e) {
    console.warn("Window resize listener unavailable:", e)
  }

  unlistenResizeEvent = await listen("window-resize", (event) => {
    const { width, height } = event.payload as { width: number; height: number }
    invoke("set_window_size", { width, height }).catch(console.error)
  })

  await listen("incoming-alert", (event) => {
    houseStore.addRecentAlert(event.payload as any)
  })

  await listen("peer-update", (event) => {
    houseStore.updatePeer(event.payload as any)
  })
}

onMounted(() => {
  init()
})

onUnmounted(() => {
  unlistenResized?.()
  unlistenResizeEvent?.()
  if (saveSizeTimer) clearTimeout(saveSizeTimer)
})

// Native OS corner resize dragging
async function onResizeMouseDown(e: MouseEvent) {
  e.preventDefault()
  e.stopPropagation()
  try {
    await getCurrentWindow().startResizeDragging("SouthEast")
  } catch (err) {
    console.warn("startResizeDragging unavailable:", err)
  }
}

// Drawer handlers
function openManage(tab: "members" | "alerts" | "history" = "members") {
  manageInitialTab.value = tab
  activeDrawer.value = "manage"
}

function openSettings() {
  activeDrawer.value = "settings"
}

function closeDrawer() {
  activeDrawer.value = null
}

async function handleCreateHouse(payload: { name: string; pin: string; deviceName: string }) {
  try {
    await houseStore.createHouse(payload)
  } catch {
    // Error is stored on houseStore.error for OnboardingView
  }
}

async function handleJoinHouse(payload: { pin: string; deviceName: string }) {
  try {
    await houseStore.joinHouse(payload)
  } catch {
    // Error is stored on houseStore.error for OnboardingView
  }
}

// Computed
function handleLeaveHouse() {
  closeDrawer()
  houseStore.leaveHouse()
}

const isOnboarding = computed(() => !houseStore.houseId)
const currentView = computed(() => {
  if (isOnboarding.value) return "onboarding"
  if (activeDrawer.value === "manage") return "manage"
  if (activeDrawer.value === "settings") return "settings"
  return "main"
})
</script>

<template>
  <div
    class="app"
    :class="houseStore.cardDensity === 'compact' ? 'app--compact' : 'app--comfort'"
    :style="themeVars"
    data-tauri-drag-region
    @mousedown.self="closeDrawer"
  >
    <!-- Main View -->
    <div v-if="currentView === 'main'" class="main-view animate-fade-in" data-tauri-drag-region>
      <Header
        :house-name="houseStore.houseName"
        :member-count="houseStore.peers.length"
        :muted="houseStore.muted"
        @manage-click="openManage('members')"
        @new-alert-click="openManage('alerts')"
        @settings-click="openSettings"
        @unmute-click="houseStore.updateBehavior({ muted: false })"
      />

      <div class="member-list stagger-children" role="list" data-tauri-drag-region>
        <MemberCard
          v-for="peer in houseStore.peers"
          :key="peer.peerId"
          :peer="peer"
          :is-self="peer.peerId === houseStore.selfPeerId"
          :is-recording="Boolean(houseStore.isRecording[peer.peerId])"
          :recording-seconds="houseStore.recordingSeconds[peer.peerId] || 0"
          :custom-alerts="Object.values(houseStore.customAlerts)"
          @mic-click="houseStore.startVoiceRecording(peer.peerId)"
          @mic-stop="houseStore.stopVoiceRecording(peer.peerId)"
          @alert-click="houseStore.sendDefaultAlert(peer.peerId)"
          @custom-alert-click="(_peerId, alertId) => houseStore.sendCustomAlert(peer.peerId, alertId)"
          @create-alert-click="openManage('alerts')"
        />
      </div>

      <RecentAlerts
        :alerts="houseStore.recentAlerts"
        @replay="houseStore.replayAlert($event)"
      />
    </div>

    <!-- Manage Drawer -->
    <ManageDrawer
      v-if="currentView === 'manage'"
      :peers="houseStore.peers"
      :self-peer-id="houseStore.selfPeerId"
      :volume="houseStore.volume"
      :custom-alerts="houseStore.customAlerts"
      :recent-alerts="houseStore.alertHistory"
      :initial-tab="manageInitialTab"
      @close="closeDrawer"
      @rename-peer="houseStore.renamePeer($event.id, $event.name)"
      @remove-peer="houseStore.removePeer($event)"
      @refresh-peers="houseStore.refreshPeers()"
      @add-custom-alert="houseStore.addCustomAlert($event)"
      @delete-custom-alert="houseStore.deleteCustomAlert($event)"
      @replay-alert="houseStore.replayAlert($event)"
      @clear-history="houseStore.clearAlertHistory"
    />

    <!-- Settings Drawer -->
    <SettingsDrawer
      v-if="currentView === 'settings'"
      :volume="houseStore.volume"
      :auto-play="houseStore.autoPlay"
      :show-notifications="houseStore.showNotifications"
      :always-on-top="houseStore.alwaysOnTop"
      :muted="houseStore.muted"
      :launch-on-startup="houseStore.launchOnStartup"
      :firewall-allowed="houseStore.firewallAllowed"
      :is-dev-build="houseStore.isDevBuild"
      :house-name="houseStore.houseName"
      :house-id="houseStore.houseId"
      :pin="houseStore.pin"
      :self-name="houseStore.selfName"
      :glass-blur="houseStore.glassBlur"
      :glass-darkness="houseStore.glassDarkness"
      :accent-color="houseStore.accentColor"
      :card-density="houseStore.cardDensity"
      @close="closeDrawer"
      @volume-change="houseStore.setVolume($event)"
      @pin-change="houseStore.changePin($event)"
      @name-change="houseStore.setSelfName($event)"
      @house-name-change="houseStore.renameHouse($event)"
      @appearance-change="houseStore.updateAppearance($event)"
      @behavior-change="houseStore.updateBehavior($event)"
      @startup-change="houseStore.toggleLaunchOnStartup($event)"
      @allow-firewall="houseStore.allowFirewallAccess()"
      @test-sound="houseStore.testSound()"
      @refresh-peers="houseStore.refreshPeers()"
      @leave-house="handleLeaveHouse"
    />

    <!-- Onboarding View -->
    <OnboardingView
      v-if="currentView === 'onboarding'"
      :loading="houseStore.loading"
      :error-message="houseStore.error"
      @create-house="handleCreateHouse"
      @join-house="handleJoinHouse"
    />

    <!-- Floating Toast Pill -->
    <div
      v-if="houseStore.toast"
      class="toast-pill"
      :class="{ 'toast-pill--error': houseStore.toast.kind === 'error' }"
      role="status"
    >
      {{ houseStore.toast.message }}
    </div>

    <!-- Corner Resize Grip -->
    <div
      class="resize-grip"
      @mousedown="onResizeMouseDown"
      aria-label="Resize window"
      role="slider"
      aria-orientation="both"
      title="Drag to resize"
    >
      <svg viewBox="0 0 16 16" aria-hidden="true">
        <path d="M13 5L5 13M13 9L9 13M13 13L13 13" />
      </svg>
    </div>
  </div>
</template>

<style scoped>
.main-view {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: var(--density-gap);
  min-height: 0;
  min-width: 0;
}

.member-list {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: var(--density-gap);
  overflow-y: auto;
  overflow-x: visible;
  padding-right: 2px;
  min-height: 0;
}

.member-list::-webkit-scrollbar {
  width: 4px;
}

.member-list::-webkit-scrollbar-track {
  background: transparent;
}

.member-list::-webkit-scrollbar-thumb {
  background: var(--glass-border);
  border-radius: 2px;
}
</style>
