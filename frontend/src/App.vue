<script setup lang="ts">
import {
  NConfigProvider,
  NDialogProvider,
  NGlobalStyle,
  NMessageProvider,
  NNotificationProvider,
  dateZhCN,
  zhCN,
} from 'naive-ui'
import { onMounted, onUnmounted } from 'vue'
import MainLayout from './components/layout/MainLayout.vue'
import { useThemeStore } from './stores/theme'

const themeStore = useThemeStore()

const preventZoom = (e: Event) => e.preventDefault()

const preventMultiTouchZoom = (e: TouchEvent) => {
  if (e.touches.length <= 1) return
  const target = e.target as HTMLElement | null
  if (target?.closest('[data-allow-pinch="true"]')) return
  e.preventDefault()
}

onMounted(() => {
  document.addEventListener('gesturestart', preventZoom, { passive: false })
  document.addEventListener('gesturechange', preventZoom, { passive: false })
  document.addEventListener('gestureend', preventZoom, { passive: false })
  document.addEventListener('touchmove', preventMultiTouchZoom, { passive: false })
})

onUnmounted(() => {
  document.removeEventListener('gesturestart', preventZoom)
  document.removeEventListener('gesturechange', preventZoom)
  document.removeEventListener('gestureend', preventZoom)
  document.removeEventListener('touchmove', preventMultiTouchZoom)
})
</script>

<template>
  <n-config-provider
    :theme="themeStore.theme"
    :theme-overrides="themeStore.themeOverrides"
    :locale="zhCN"
    :date-locale="dateZhCN"
  >
    <n-global-style />
    <n-message-provider>
      <n-notification-provider>
        <n-dialog-provider>
          <MainLayout />
        </n-dialog-provider>
      </n-notification-provider>
    </n-message-provider>
  </n-config-provider>
</template>
