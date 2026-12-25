<script setup lang="ts">
import { h, ref } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import {
  NButton,
  NDropdown,
  NIcon,
  NLayout,
  NLayoutContent,
  NLayoutHeader,
  NMenu,
  type MenuOption,
  useMessage,
} from 'naive-ui'
import {
  ArrowUpload24Regular as UploadIcon,
  DoorArrowRight20Regular as LogoutIcon,
  Folder24Regular as FolderIcon,
  Image24Regular as GalleryIcon,
  Navigation24Regular as MenuIcon,
  Settings24Regular as SettingsIcon,
  WeatherMoon24Regular as MoonIcon,
  WeatherSunny24Regular as SunIcon,
} from '@vicons/fluent'
import { useThemeStore } from '../../stores/theme'
import { useAppConfigStore } from '../../stores/appConfig'
import { useUploadStore } from '../../stores/upload'
import { useModelActivationMonitor } from '../../composables/useModelActivationMonitor'
import UploadProgressDock from '../upload/UploadProgressDock.vue'

const route = useRoute()
const router = useRouter()
const message = useMessage()
const themeStore = useThemeStore()
const appConfig = useAppConfigStore()
const uploadStore = useUploadStore()

useModelActivationMonitor()

const fileInputRef = ref<HTMLInputElement | null>(null)
const folderInputRef = ref<HTMLInputElement | null>(null)

function renderIcon(icon: unknown) {
  return () => h(NIcon, null, { default: () => h(icon as never) })
}

const menuOptions: MenuOption[] = [
  {
    label: () => h(RouterLink, { to: '/gallery' }, { default: () => '图库' }),
    key: 'gallery',
    icon: renderIcon(GalleryIcon),
  },
  {
    label: () => h(RouterLink, { to: '/settings' }, { default: () => '设置' }),
    key: 'settings',
    icon: renderIcon(SettingsIcon),
  },
]

const uploadOptions = [
  { label: '选择图片文件', key: 'files', icon: renderIcon(GalleryIcon) },
  { label: '导入文件夹', key: 'folder', icon: renderIcon(FolderIcon) },
]

function handleUploadMenu(key: string) {
  if (key === 'files') fileInputRef.value?.click()
  else if (key === 'folder') folderInputRef.value?.click()
}

function handleFileSelect(e: Event) {
  const input = e.target as HTMLInputElement
  if (!input.files?.length) return
  const count = uploadStore.enqueueFiles(Array.from(input.files))
  if (count > 0) message.info(`已加入 ${count} 张图片到上传队列`)
  else message.warning('未找到支持的图片文件')
  input.value = ''
}

function handleLogout() {
  localStorage.removeItem('token')
  router.push('/login')
}
</script>

<template>
  <n-layout class="h-screen">
    <n-layout-header v-if="route.name !== 'login'" bordered class="h-14 flex items-center px-4 justify-between">
      <div class="flex items-center shrink-0 mr-4">
        <router-link to="/gallery" class="text-lg font-bold tracking-tight no-underline text-inherit">
          {{ appConfig.siteTitle }}
        </router-link>
      </div>

      <div class="hidden sm:flex flex-1 min-w-0 items-center justify-end">
        <n-menu mode="horizontal" :options="menuOptions" :value="String(route.name)" responsive />

        <div class="flex items-center ml-3 gap-1.5">
          <n-dropdown trigger="click" :options="uploadOptions" @select="handleUploadMenu">
            <n-button size="small" secondary type="primary">
              <template #icon><n-icon><UploadIcon /></n-icon></template>
              上传
            </n-button>
          </n-dropdown>

          <n-button circle quaternary @click="themeStore.toggleTheme" aria-label="切换主题">
            <template #icon>
              <n-icon>
                <MoonIcon v-if="themeStore.isDark" />
                <SunIcon v-else />
              </n-icon>
            </template>
          </n-button>

          <n-button v-if="appConfig.passwordSet" circle quaternary @click="handleLogout" aria-label="退出登录">
            <template #icon><n-icon><LogoutIcon /></n-icon></template>
          </n-button>
        </div>
      </div>

      <div class="sm:hidden flex items-center gap-1.5">
        <n-dropdown trigger="click" :options="uploadOptions" @select="handleUploadMenu">
          <n-button circle quaternary>
            <template #icon><n-icon><UploadIcon /></n-icon></template>
          </n-button>
        </n-dropdown>
        <n-button circle quaternary @click="themeStore.toggleTheme">
          <template #icon>
            <n-icon>
              <MoonIcon v-if="themeStore.isDark" />
              <SunIcon v-else />
            </n-icon>
          </template>
        </n-button>
        <n-button v-if="appConfig.passwordSet" circle quaternary @click="handleLogout">
          <template #icon><n-icon><LogoutIcon /></n-icon></template>
        </n-button>
        <n-dropdown trigger="click" :options="menuOptions">
          <n-button text style="font-size: 22px">
            <n-icon><MenuIcon /></n-icon>
          </n-button>
        </n-dropdown>
      </div>

      <input ref="fileInputRef" type="file" accept="image/*" multiple class="hidden" @change="handleFileSelect" />
      <input ref="folderInputRef" type="file" webkitdirectory directory multiple class="hidden" @change="handleFileSelect" />
    </n-layout-header>

    <n-layout-content
      class="bg-gray-50 dark:bg-neutral-950"
      :style="route.name === 'login' ? 'height: 100vh' : 'height: calc(100vh - 56px)'"
    >
      <div class="h-full overflow-hidden">
        <router-view />
      </div>
    </n-layout-content>

    <UploadProgressDock v-if="route.name !== 'login'" />
  </n-layout>
</template>
