<script setup lang="ts">
import { h, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { NButton, NDropdown, NIcon, NTooltip, useMessage } from 'naive-ui'
import {
  ArrowUpload24Regular as UploadIcon,
  DoorArrowRight20Regular as LogoutIcon,
  Folder24Regular as FolderIcon,
  Image24Regular as ImageIcon,
  Settings24Regular as SettingsIcon,
  WeatherMoon24Regular as MoonIcon,
  WeatherSunny24Regular as SunIcon,
} from '@vicons/fluent'
import { useThemeStore } from '../../stores/theme'
import { useAppConfigStore } from '../../stores/appConfig'
import { useUploadStore } from '../../stores/upload'

const emit = defineEmits<{
  (e: 'brand-click'): void
}>()

const route = useRoute()
const router = useRouter()
const message = useMessage()
const themeStore = useThemeStore()
const appConfig = useAppConfigStore()
const uploadStore = useUploadStore()

const fileInputRef = ref<HTMLInputElement | null>(null)
const folderInputRef = ref<HTMLInputElement | null>(null)

const uploadMenuOptions = [
  {
    label: '选择图片文件',
    key: 'files',
    icon: () => h(NIcon, null, { default: () => h(ImageIcon) }),
  },
  {
    label: '导入整个文件夹',
    key: 'folder',
    icon: () => h(NIcon, null, { default: () => h(FolderIcon) }),
  },
]

function handleUploadSelect(key: string) {
  if (key === 'files') fileInputRef.value?.click()
  else if (key === 'folder') folderInputRef.value?.click()
}

function handleFileInput(e: Event) {
  const input = e.target as HTMLInputElement
  if (!input.files?.length) return
  const count = uploadStore.enqueueFiles(Array.from(input.files))
  if (count > 0) {
    message.info(`已加入 ${count} 张图片到上传队列`)
  } else {
    message.warning('未找到支持的图片文件')
  }
  input.value = ''
}

function handleBrandClick() {
  if (route.name !== 'gallery') {
    router.push('/gallery')
  } else {
    emit('brand-click')
  }
}

function handleLogout() {
  localStorage.removeItem('token')
  router.push('/login')
}
</script>

<template>
  <header class="sticky top-0 z-30 flex h-14 shrink-0 items-center gap-3 border-b border-slate-200/80 bg-white/90 px-4 backdrop-blur dark:border-zinc-800 dark:bg-zinc-900/90">
    <!-- Brand -->
    <button
      type="button"
      class="flex shrink-0 items-center gap-2 rounded-lg px-2 py-1 text-left transition hover:bg-slate-100 dark:hover:bg-zinc-800"
      @click="handleBrandClick"
    >
      <div class="flex h-7 w-7 items-center justify-center rounded-lg bg-emerald-600 text-xs font-bold text-white shadow-sm">
        AI
      </div>
      <span class="hidden text-base font-semibold tracking-tight sm:inline">{{ appConfig.siteTitle }}</span>
    </button>

    <!-- Center slot (Omnibar on gallery, title on settings) -->
    <div class="flex min-w-0 flex-1 items-center justify-center">
      <slot />
    </div>

    <!-- Right actions -->
    <div class="flex shrink-0 items-center gap-1.5">
      <n-dropdown trigger="click" :options="uploadMenuOptions" @select="handleUploadSelect">
        <n-button type="primary" size="small" secondary>
          <template #icon>
            <n-icon><UploadIcon /></n-icon>
          </template>
          <span class="hidden sm:inline">上传</span>
        </n-button>
      </n-dropdown>

      <input ref="fileInputRef" type="file" accept="image/*" multiple class="hidden" @change="handleFileInput" />
      <input ref="folderInputRef" type="file" webkitdirectory directory multiple class="hidden" @change="handleFileInput" />

      <n-tooltip trigger="hover">
        <template #trigger>
          <n-button
            circle
            quaternary
            size="small"
            :type="route.name === 'settings' ? 'primary' : 'default'"
            @click="router.push(route.name === 'settings' ? '/gallery' : '/settings')"
          >
            <template #icon>
              <n-icon><SettingsIcon /></n-icon>
            </template>
          </n-button>
        </template>
        {{ route.name === 'settings' ? '返回图库' : '设置与模型管理' }}
      </n-tooltip>

      <n-tooltip trigger="hover">
        <template #trigger>
          <n-button circle quaternary size="small" @click="themeStore.toggleTheme">
            <template #icon>
              <n-icon>
                <MoonIcon v-if="themeStore.isDark" />
                <SunIcon v-else />
              </n-icon>
            </template>
          </n-button>
        </template>
        切换主题
      </n-tooltip>

      <n-tooltip v-if="appConfig.passwordSet" trigger="hover">
        <template #trigger>
          <n-button circle quaternary size="small" @click="handleLogout">
            <template #icon>
              <n-icon><LogoutIcon /></n-icon>
            </template>
          </n-button>
        </template>
        退出登录
      </n-tooltip>
    </div>
  </header>
</template>
