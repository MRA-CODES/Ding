<script setup lang="ts">
import { ref, computed, watch, onMounted, onUnmounted, nextTick } from "vue"

interface Emits {
  close: []
}

const emit = defineEmits<Emits>()

interface TutorialStep {
  badge: string
  title: string
  body: string
  targetSelector: string
  tip?: string
}

const steps: TutorialStep[] = [
  {
    badge: "1 / 3",
    title: "Quick Household Actions",
    body: "Click Ding All to ring every other household device on Wi-Fi at once, or click Direct Ding to ping your chosen favorite person in one click.",
    targetSelector: '[data-tour="quick-grid"]',
    tip: "Set your favorite Direct Ding target anytime in Settings."
  },
  {
    badge: "2 / 3",
    title: "Voice Notes & Custom Chimes",
    body: "Hold any member's Mic button to record a voice note and release to send, click Ding to chime, or expand the arrow for custom presets.",
    targetSelector: '[data-tour="member-list"]'
  },
  {
    badge: "3 / 3",
    title: "Switch Remembered Houses",
    body: "Click your house badge to switch smoothly between up to 3 saved Wi-Fi houses without losing members or custom alerts.",
    targetSelector: '[data-tour="house-switcher"]'
  }
]

const stepIndex = ref(0)
const spotlightBox = ref<{ left: number; top: number; width: number; height: number } | null>(null)
const containerSize = ref({ width: 360, height: 480 })

async function measureTarget() {
  await nextTick()
  const appEl = document.querySelector(".app") as HTMLElement | null
  if (!appEl) {
    spotlightBox.value = null
    return
  }
  const appRect = appEl.getBoundingClientRect()
  containerSize.value = { width: appRect.width, height: appRect.height }

  const targetEl = document.querySelector(steps[stepIndex.value].targetSelector) as HTMLElement | null
  if (!targetEl) {
    spotlightBox.value = null
    return
  }
  const rect = targetEl.getBoundingClientRect()
  const pad = 5
  const left = Math.max(6, rect.left - appRect.left - pad)
  const top = Math.max(6, rect.top - appRect.top - pad)
  const right = Math.min(appRect.width - 6, rect.right - appRect.left + pad)
  const bottom = Math.min(appRect.height - 6, rect.bottom - appRect.top + pad)
  spotlightBox.value = {
    left,
    top,
    width: Math.max(24, right - left),
    height: Math.max(24, bottom - top)
  }
}

const placeCardBelow = computed(() => {
  if (!spotlightBox.value) return false
  const spaceBelow = containerSize.value.height - (spotlightBox.value.top + spotlightBox.value.height)
  const spaceAbove = spotlightBox.value.top
  return spaceBelow >= spaceAbove
})

const cardPositionStyle = computed(() => {
  const spot = spotlightBox.value
  if (!spot) {
    return { top: "50%", transform: "translateY(-50%)" }
  }
  if (placeCardBelow.value) {
    const topPx = Math.min(containerSize.value.height - 210, spot.top + spot.height + 16)
    return { top: `${Math.max(12, Math.round(topPx))}px` }
  }
  const bottomPx = Math.min(containerSize.value.height - 210, containerSize.value.height - spot.top + 16)
  return { bottom: `${Math.max(12, Math.round(bottomPx))}px` }
})

const arrowStyle = computed(() => {
  const spot = spotlightBox.value
  if (!spot) return null
  const centerX = Math.max(28, Math.min(containerSize.value.width - 28, spot.left + spot.width / 2))
  return { left: `${Math.round(centerX)}px` }
})

watch(stepIndex, () => {
  measureTarget()
})

function onResize() {
  measureTarget()
}

onMounted(() => {
  measureTarget()
  window.addEventListener("resize", onResize)
})

onUnmounted(() => {
  window.removeEventListener("resize", onResize)
})

function nextStep() {
  if (stepIndex.value < steps.length - 1) {
    stepIndex.value += 1
  } else {
    emit("close")
  }
}
</script>

<template>
  <div class="tutorial-backdrop" :class="{ 'tutorial-backdrop--has-spot': Boolean(spotlightBox) }">
    <!-- Spotlight Cutout Highlight Ring -->
    <div
      v-if="spotlightBox"
      class="tutorial-spotlight"
      :style="{
        left: `${spotlightBox.left}px`,
        top: `${spotlightBox.top}px`,
        width: `${spotlightBox.width}px`,
        height: `${spotlightBox.height}px`
      }"
    ></div>

    <div
      class="tutorial-card glass-strong animate-scale-in-spring"
      :class="{ 'tutorial-card--floating': Boolean(spotlightBox) }"
      :style="cardPositionStyle"
    >
      <!-- Pointer Notch pointing straight at highlighted element -->
      <div
        v-if="spotlightBox && arrowStyle"
        class="tutorial-pointer"
        :class="placeCardBelow ? 'tutorial-pointer--up' : 'tutorial-pointer--down'"
        :style="arrowStyle"
      ></div>

      <div class="tutorial-card__top">
        <span class="tutorial-badge">Quick Guide · {{ steps[stepIndex].badge }}</span>
        <button type="button" class="btn btn--ghost btn--compact" @click="emit('close')">Skip</button>
      </div>

      <h3 class="tutorial-card__title">{{ steps[stepIndex].title }}</h3>
      <p class="tutorial-card__body">{{ steps[stepIndex].body }}</p>
      <p v-if="steps[stepIndex].tip" class="tutorial-card__tip">{{ steps[stepIndex].tip }}</p>

      <div class="tutorial-dots">
        <button
          v-for="(s, i) in steps"
          :key="s.badge"
          type="button"
          class="tutorial-dot"
          :class="{ 'tutorial-dot--active': i === stepIndex }"
          @click="stepIndex = i"
          :aria-label="`Go to step ${i + 1}`"
        ></button>
      </div>

      <div class="tutorial-card__actions">
        <button
          v-if="stepIndex > 0"
          type="button"
          class="btn btn--compact"
          @click="stepIndex -= 1"
          style="flex: 1;"
        >
          Back
        </button>
        <button
          type="button"
          class="btn btn--primary btn--compact"
          @click="nextStep"
          style="flex: 1;"
        >
          {{ stepIndex === steps.length - 1 ? "Got it" : "Next" }}
        </button>
      </div>
    </div>
  </div>
</template>
