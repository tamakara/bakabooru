<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { NButton, NIcon, NTooltip } from 'naive-ui'
import {
  AddOutline,
  ChevronBackOutline,
  ChevronForwardOutline,
  CloseOutline,
  ContractOutline,
  ExpandOutline,
  RefreshOutline,
  RemoveOutline,
} from '@vicons/ionicons5'

const props = defineProps<{
  show: boolean
  src: string
  alt?: string
  hasPrev?: boolean
  hasNext?: boolean
}>()

const emit = defineEmits<{
  (e: 'update:show', value: boolean): void
  (e: 'prev'): void
  (e: 'next'): void
}>()

const MIN_SCALE = 0.25
const MAX_SCALE = 8

const scale = ref(1)
const tx = ref(0)
const ty = ref(0)
const rotation = ref(0)
const animate = ref(false)
const imgRef = ref<HTMLImageElement | null>(null)

// Auto-hide HUD controls so the image stays 100% unobstructed
const controlsVisible = ref(true)
const controlsHovered = ref(false)
let hideTimer: ReturnType<typeof setTimeout> | null = null

function clearHideTimer() {
  if (hideTimer) {
    clearTimeout(hideTimer)
    hideTimer = null
  }
}

function scheduleHideControls(delay = 2000) {
  clearHideTimer()
  if (controlsHovered.value) return
  hideTimer = setTimeout(() => {
    if (!controlsHovered.value) {
      controlsVisible.value = false
    }
  }, delay)
}

function revealControls() {
  controlsVisible.value = true
  scheduleHideControls(2000)
}

function onControlsEnter() {
  controlsHovered.value = true
  clearHideTimer()
  controlsVisible.value = true
}

function onControlsLeave() {
  controlsHovered.value = false
  scheduleHideControls(1200)
}

// Pointer tracking (supports single-pointer drag & two-finger pinch zoom)
const pointers = new Map<number, { x: number; y: number }>()
let dragging = false
let dragStartX = 0
let dragStartY = 0
let originTx = 0
let originTy = 0
let dragMoved = false
let pinchStartDist = 0
let pinchStartScale = 1

const percentText = computed(() => `${Math.round(scale.value * 100)}%`)

const imgStyle = computed(() => ({
  transform: `translate3d(${tx.value}px, ${ty.value}px, 0) scale(${scale.value}) rotate(${rotation.value}deg)`,
  transition: animate.value ? 'transform 180ms cubic-bezier(0.2, 0.8, 0.2, 1)' : 'none',
}))

function clampScale(val: number) {
  return Math.min(MAX_SCALE, Math.max(MIN_SCALE, val))
}

function resetTransform(smooth = false) {
  animate.value = smooth
  scale.value = 1
  tx.value = 0
  ty.value = 0
  rotation.value = 0
}

function zoomAt(nextScale: number, clientX: number, clientY: number, smooth = false) {
  const clamped = clampScale(nextScale)
  if (clamped === scale.value) return
  animate.value = smooth
  const cx = window.innerWidth / 2
  const cy = window.innerHeight / 2
  const px = clientX - cx
  const py = clientY - cy
  const k = clamped / scale.value
  tx.value = px - (px - tx.value) * k
  ty.value = py - (py - ty.value) * k
  scale.value = clamped
}

function zoomByStep(multiplier: number) {
  zoomAt(scale.value * multiplier, window.innerWidth / 2, window.innerHeight / 2, true)
}

function zoomOriginalSize() {
  const el = imgRef.value
  if (!el || !el.naturalWidth || !el.clientWidth) {
    resetTransform(true)
    return
  }
  const targetScale = clampScale(el.naturalWidth / el.clientWidth)
  animate.value = true
  scale.value = targetScale
  tx.value = 0
  ty.value = 0
}

function rotateClockwise() {
  animate.value = true
  rotation.value = (rotation.value + 90) % 360
}

function handleWheel(e: WheelEvent) {
  e.preventDefault()
  const deltaY = e.deltaMode === 1 ? e.deltaY * 32 : e.deltaMode === 2 ? e.deltaY * 400 : e.deltaY
  const factor = Math.exp(-deltaY * 0.0016)
  zoomAt(scale.value * factor, e.clientX, e.clientY, false)
}

function handleDoubleClick(e: MouseEvent) {
  if (scale.value <= 1.05) {
    zoomAt(2.5, e.clientX, e.clientY, true)
  } else {
    resetTransform(true)
  }
}

function getPinchDistance() {
  const pts = Array.from(pointers.values())
  if (pts.length < 2) return 0
  return Math.hypot(pts[0]!.x - pts[1]!.x, pts[0]!.y - pts[1]!.y)
}

function getPinchCenter() {
  const pts = Array.from(pointers.values())
  return {
    x: (pts[0]!.x + pts[1]!.x) / 2,
    y: (pts[0]!.y + pts[1]!.y) / 2,
  }
}

function handlePointerDown(e: PointerEvent) {
  if (e.pointerType === 'mouse' && e.button !== 0) return
  ;(e.currentTarget as HTMLElement).setPointerCapture(e.pointerId)
  pointers.set(e.pointerId, { x: e.clientX, y: e.clientY })
  animate.value = false

  if (pointers.size === 1) {
    dragging = true
    dragMoved = false
    dragStartX = e.clientX
    dragStartY = e.clientY
    originTx = tx.value
    originTy = ty.value
  } else if (pointers.size === 2) {
    dragging = false
    pinchStartDist = getPinchDistance()
    pinchStartScale = scale.value
  }
}

function handlePointerMove(e: PointerEvent) {
  if (!pointers.has(e.pointerId)) return
  pointers.set(e.pointerId, { x: e.clientX, y: e.clientY })

  if (pointers.size === 2 && pinchStartDist > 0) {
    const dist = getPinchDistance()
    const center = getPinchCenter()
    zoomAt(pinchStartScale * (dist / pinchStartDist), center.x, center.y, false)
    dragMoved = true
    return
  }

  if (dragging) {
    const dx = e.clientX - dragStartX
    const dy = e.clientY - dragStartY
    if (Math.abs(dx) > 4 || Math.abs(dy) > 4) {
      dragMoved = true
      controlsVisible.value = false
      clearHideTimer()
    }
    tx.value = originTx + dx
    ty.value = originTy + dy
  }
}

function handlePointerUp(e: PointerEvent) {
  pointers.delete(e.pointerId)
  if (pointers.size === 0) {
    dragging = false
    pinchStartDist = 0
  } else if (pointers.size === 1) {
    const remaining = Array.from(pointers.values())[0]!
    dragging = true
    dragStartX = remaining.x
    dragStartY = remaining.y
    originTx = tx.value
    originTy = ty.value
  }
}

function handleImageTap() {
  if (dragMoved) {
    dragMoved = false
    return
  }
  if (controlsVisible.value) {
    clearHideTimer()
    controlsVisible.value = false
  } else {
    revealControls()
  }
}

function handleBackdropClick() {
  if (dragMoved) {
    dragMoved = false
    return
  }
  emit('update:show', false)
}

function handleKeydown(e: KeyboardEvent) {
  if (!props.show) return
  if (e.key === 'Escape') {
    e.preventDefault()
    e.stopPropagation()
    emit('update:show', false)
  } else if (e.key === 'ArrowLeft' && props.hasPrev) {
    e.preventDefault()
    e.stopPropagation()
    emit('prev')
  } else if (e.key === 'ArrowRight' && props.hasNext) {
    e.preventDefault()
    e.stopPropagation()
    emit('next')
  } else if (e.key === '+' || e.key === '=') {
    e.preventDefault()
    zoomByStep(1.25)
  } else if (e.key === '-') {
    e.preventDefault()
    zoomByStep(0.8)
  } else if (e.key === '0') {
    e.preventDefault()
    resetTransform(true)
  }
}

watch(
  () => [props.show, props.src],
  ([visible]) => {
    if (visible) {
      resetTransform(false)
      pointers.clear()
      dragging = false
      dragMoved = false
      controlsHovered.value = false
      revealControls()
    } else {
      clearHideTimer()
    }
  }
)

watch(
  () => props.show,
  (visible) => {
    if (visible) {
      window.addEventListener('keydown', handleKeydown, true)
    } else {
      window.removeEventListener('keydown', handleKeydown, true)
    }
  },
  { immediate: true }
)

onUnmounted(() => {
  clearHideTimer()
  window.removeEventListener('keydown', handleKeydown, true)
})
</script>

<template>
  <Teleport to="body">
    <div
      v-if="show"
      data-allow-pinch="true"
      class="fixed inset-0 z-[3000] bg-black/95 select-none overflow-hidden flex items-center justify-center touch-none"
      @wheel.prevent="handleWheel"
      @mousemove="revealControls"
      @click.self="handleBackdropClick"
    >
      <!-- 主图（支持滚轮无级缩放与左键十字拖拽平移） -->
      <img
        ref="imgRef"
        :src="src"
        :alt="alt || 'preview'"
        :style="imgStyle"
        class="max-w-[98vw] max-h-[96dvh] object-contain cursor-move will-change-transform"
        draggable="false"
        @pointerdown="handlePointerDown"
        @pointermove="handlePointerMove"
        @pointerup="handlePointerUp"
        @pointercancel="handlePointerUp"
        @dblclick.stop="handleDoubleClick"
        @click.stop="handleImageTap"
      />

      <!-- 右上角关闭（静止自动淡出，避免遮挡画面） -->
      <n-button
        circle
        quaternary
        class="!fixed top-4 right-4 z-10 !bg-black/25 hover:!bg-black/60 !text-white/85 hover:!text-white backdrop-blur-sm transition-opacity duration-300"
        :class="controlsVisible ? 'opacity-75 hover:opacity-100' : 'opacity-0 pointer-events-none'"
        aria-label="关闭预览"
        @mouseenter="onControlsEnter"
        @mouseleave="onControlsLeave"
        @click="emit('update:show', false)"
      >
        <template #icon><n-icon size="22" :component="CloseOutline" /></template>
      </n-button>

      <!-- 左右切换（半透明 + 自动隐藏） -->
      <div
        v-if="hasPrev"
        class="fixed left-4 top-1/2 -translate-y-1/2 z-10 p-2 rounded-full bg-black/25 hover:bg-black/60 text-white/80 hover:text-white backdrop-blur-sm cursor-pointer transition-all duration-300 flex items-center justify-center"
        :class="controlsVisible ? 'opacity-70 hover:opacity-100' : 'opacity-0 pointer-events-none'"
        @mouseenter="onControlsEnter"
        @mouseleave="onControlsLeave"
        @click.stop="emit('prev')"
      >
        <n-icon size="28" :component="ChevronBackOutline" />
      </div>
      <div
        v-if="hasNext"
        class="fixed right-4 top-1/2 -translate-y-1/2 z-10 p-2 rounded-full bg-black/25 hover:bg-black/60 text-white/80 hover:text-white backdrop-blur-sm cursor-pointer transition-all duration-300 flex items-center justify-center"
        :class="controlsVisible ? 'opacity-70 hover:opacity-100' : 'opacity-0 pointer-events-none'"
        @mouseenter="onControlsEnter"
        @mouseleave="onControlsLeave"
        @click.stop="emit('next')"
      >
        <n-icon size="28" :component="ChevronForwardOutline" />
      </div>

      <!-- 底部悬浮工具条（轻透明玻璃 + 静止自动隐藏） -->
      <div
        class="fixed bottom-5 left-1/2 -translate-x-1/2 z-10 flex items-center gap-1 px-2.5 py-1 rounded-full bg-black/35 hover:bg-black/65 border border-white/10 backdrop-blur-md text-white shadow-lg transition-all duration-300"
        :class="controlsVisible ? 'opacity-75 hover:opacity-100' : 'opacity-0 pointer-events-none'"
        @mouseenter="onControlsEnter"
        @mouseleave="onControlsLeave"
        @click.stop
      >
        <n-tooltip trigger="hover">
          <template #trigger>
            <n-button circle quaternary size="small" class="!text-white" @click="zoomByStep(0.8)">
              <template #icon><n-icon :component="RemoveOutline" /></template>
            </n-button>
          </template>
          缩小 (-)
        </n-tooltip>

        <n-tooltip trigger="hover">
          <template #trigger>
            <button
              type="button"
              class="px-2 py-0.5 text-xs tabular-nums text-white/90 hover:text-white rounded hover:bg-white/10 transition-colors cursor-pointer bg-transparent border-0"
              @click="resetTransform(true)"
            >
              {{ percentText }}
            </button>
          </template>
          适应屏幕 (0)
        </n-tooltip>

        <n-tooltip trigger="hover">
          <template #trigger>
            <n-button circle quaternary size="small" class="!text-white" @click="zoomByStep(1.25)">
              <template #icon><n-icon :component="AddOutline" /></template>
            </n-button>
          </template>
          放大 (+)
        </n-tooltip>

        <div class="w-px h-4 bg-white/15 mx-0.5" />

        <n-tooltip trigger="hover">
          <template #trigger>
            <n-button circle quaternary size="small" class="!text-white" @click="resetTransform(true)">
              <template #icon><n-icon :component="ContractOutline" /></template>
            </n-button>
          </template>
          适应屏幕
        </n-tooltip>

        <n-tooltip trigger="hover">
          <template #trigger>
            <n-button circle quaternary size="small" class="!text-white" @click="zoomOriginalSize">
              <template #icon><n-icon :component="ExpandOutline" /></template>
            </n-button>
          </template>
          1:1 原始尺寸
        </n-tooltip>

        <n-tooltip trigger="hover">
          <template #trigger>
            <n-button circle quaternary size="small" class="!text-white" @click="rotateClockwise">
              <template #icon><n-icon :component="RefreshOutline" /></template>
            </n-button>
          </template>
          顺时针旋转 90°
        </n-tooltip>
      </div>
    </div>
  </Teleport>
</template>
