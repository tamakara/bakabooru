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

onMounted(() => {
  document.addEventListener('gesturestart', preventZoom)
})

onUnmounted(() => {
  document.removeEventListener('gesturestart', preventZoom)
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
