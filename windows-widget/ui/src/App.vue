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
import TutorialOverlay from "@/components/TutorialOverlay.vue"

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

async function handleJoinHouse(payload: { pin: string; deviceName: string; preferredHouseId?: string | null }) {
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
    :class="[
      houseStore.cardDensity === 'compact' ? 'app--compact' : 'app--comfort',
      houseStore.glassStyle === 'clear_glow' ? 'app--clear-glow' : 'app--frosted'
    ]"
    :style="themeVars"
    data-tauri-drag-region
    @mousedown.self="closeDrawer"
  >
    <!-- Main View -->
    <div v-if="currentView === 'main'" class="main-view" data-tauri-drag-region>
      <!-- 2x2 Upper Grid:
           Row 1: [B1: Ding All Square] | [Big Clock / Date / Ding • House + Actions]
           Row 2: [Emergency Square]    | [Direct Ding Square] -->
      <div class="upper-grid" data-tour="quick-grid" data-tauri-drag-region>
        <div class="upper-grid__row1" data-tauri-drag-region>
          <!-- B1: Ding All Square Glass Tile -->
          <button
            type="button"
            class="quick-tile quick-tile--b1"
            @click="houseStore.sendDingAll()"
            title="Ding all online household devices"
          >
            <span class="quick-tile__icon">
              <svg width="16" height="16" viewBox="0 0 24 24" stroke="currentColor" fill="none" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <path d="M18 8A6 6 0 0 0 6 8c0 7-3 9-3 9h18s-3-2-3-9" />
                <path d="M13.73 21a2 2 0 0 1-3.46 0" />
              </svg>
            </span>
            <span class="quick-tile__title">Ding All</span>
            <span class="quick-tile__sub">
              {{
                Math.max(0, houseStore.peers.length - 1) === 0
                  ? "No other devices"
                  : `Ring ${houseStore.peers.length - 1} devices`
              }}
            </span>
          </button>

          <!-- Top-Right 3 lines -->
          <Header
            :house-name="houseStore.houseName"
            :house-id="houseStore.houseId"
            :member-count="houseStore.peers.length"
            :online-count="houseStore.onlinePeers.length"
            :saved-houses="houseStore.savedHouses"
            :muted="houseStore.muted"
            @manage-click="openManage('members')"
            @new-alert-click="openManage('alerts')"
            @settings-click="openSettings"
            @unmute-click="houseStore.updateBehavior({ muted: false })"
            @switch-house="houseStore.switchHouse($event)"
            @add-another-house="houseStore.prepareAddAnotherHouse()"
            @forget-house="houseStore.forgetSavedHouse($event)"
          />
        </div>

        <div class="upper-grid__row2">
          <button
            type="button"
            class="quick-tile"
            @click="houseStore.sendUrgentAll()"
            title="Emergency household alarm"
          >
            <span class="quick-tile__icon quick-tile__icon--neutral">
              <svg width="15" height="15" viewBox="0 0 24 24" stroke="currentColor" fill="none" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <path d="M10.29 3.86L1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z" />
                <line x1="12" y1="9" x2="12" y2="13" />
                <line x1="12" y1="17" x2="12.01" y2="17" />
              </svg>
            </span>
            <span class="quick-tile__title">Emergency</span>
            <span class="quick-tile__sub">House alarm</span>
          </button>

          <button
            type="button"
            class="quick-tile"
            @click="houseStore.sendQuickPersonAlert()"
            title="Direct ding your favorite household member (set in Settings)"
          >
            <span class="quick-tile__icon">
              <svg width="15" height="15" viewBox="0 0 24 24" stroke="currentColor" fill="none" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2" />
                <circle cx="12" cy="7" r="4" />
              </svg>
            </span>
            <span class="quick-tile__title">Direct Ding</span>
            <span class="quick-tile__sub">
              {{
                houseStore.quickTargetPeer
                  ? `To ${houseStore.quickTargetPeer.peerName}`
                  : "Test self"
              }}
            </span>
          </button>
        </div>
      </div>

      <!-- Emergency Stop Banner -->
      <div v-if="houseStore.isUrgentPlaying" class="urgent-banner">
        <span>Emergency alert ringing</span>
        <button type="button" class="btn btn--danger btn--compact" @click="houseStore.stopUrgentPlayback()">
          Stop Ring
        </button>
      </div>

      <div class="member-list" role="list" data-tour="member-list" data-tauri-drag-region>
        <MemberCard
          v-for="peer in houseStore.peers"
          :key="peer.peerId"
          :peer="peer"
          :is-self="peer.peerId === houseStore.selfPeerId"
          :role="houseStore.roleForPeer(peer.peerId)"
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
      :self-role="houseStore.selfRole"
      :owner-peer-id="houseStore.ownerPeerId"
      :admin-peer-ids="houseStore.adminPeerIds"
      :volume="houseStore.volume"
      :custom-alerts="houseStore.customAlerts"
      :recent-alerts="houseStore.alertHistory"
      :initial-tab="manageInitialTab"
      @close="closeDrawer"
      @rename-peer="houseStore.renamePeer($event.id, $event.name)"
      @toggle-admin="houseStore.togglePeerAdmin($event)"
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
      :self-role="houseStore.selfRole"
      :can-edit-house="houseStore.canEditHouse"
      :saved-houses="houseStore.savedHouses"
      :other-peers="houseStore.otherPeers"
      :pinned-quick-peer-id="houseStore.pinnedQuickPeerId"
      :pin="houseStore.pin"
      :self-name="houseStore.selfName"
      :glass-blur="houseStore.glassBlur"
      :glass-darkness="houseStore.glassDarkness"
      :accent-color="houseStore.accentColor"
      :card-density="houseStore.cardDensity"
      :glass-style="houseStore.glassStyle"
      @close="closeDrawer"
      @volume-change="houseStore.setVolume($event)"
      @pin-change="houseStore.changePin($event)"
      @name-change="houseStore.setSelfName($event)"
      @house-name-change="houseStore.renameHouse($event)"
      @appearance-change="houseStore.updateAppearance($event)"
      @behavior-change="houseStore.updateBehavior($event)"
      @set-pinned-quick-peer="houseStore.setPinnedQuickPeer($event)"
      @switch-house="closeDrawer(); houseStore.switchHouse($event)"
      @add-another-house="closeDrawer(); houseStore.prepareAddAnotherHouse()"
      @forget-house="houseStore.forgetSavedHouse($event)"
      @show-tutorial="houseStore.openTutorial()"
      @startup-change="houseStore.toggleLaunchOnStartup($event)"
      @allow-firewall="houseStore.allowFirewallAccess()"
      @test-sound="houseStore.testSound()"
      @refresh-peers="houseStore.refreshPeers()"
      @leave-house="handleLeaveHouse"
      @quit-app="houseStore.quitWidget()"
    />

    <!-- Onboarding View -->
    <OnboardingView
      v-if="currentView === 'onboarding'"
      :loading="houseStore.loading"
      :error-message="houseStore.error"
      :saved-houses="houseStore.savedHouses"
      @create-house="handleCreateHouse"
      @join-house="handleJoinHouse"
      @switch-house="houseStore.switchHouse($event)"
    />

    <!-- Skippable Tutorial Overlay -->
    <TutorialOverlay
      v-if="houseStore.showTutorial && houseStore.houseId"
      @close="houseStore.completeTutorial()"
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
