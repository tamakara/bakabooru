<script setup lang="ts">
import { computed, h, ref } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import {
  NButton,
  NDropdown,
  NIcon,
  NLayout,
  NLayoutContent,
  NLayoutHeader,
  NMenu,
  NTooltip,
  type MenuOption,
  useMessage,
} from 'naive-ui'
import {
  ArrowUpload24Regular as UploadIcon,
  Cube24Regular as ModelIcon,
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
import UploadProgressDock from '../upload/UploadProgressDock.vue'

const route = useRoute()
const router = useRouter()
const message = useMessage()
const themeStore = useThemeStore()
const appConfig = useAppConfigStore()
const uploadStore = useUploadStore()

const isStandaloneRoute = computed(() => route.name === 'login' || route.name === 'boot')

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
    label: () => h(RouterLink, { to: '/models' }, { default: () => '模型' }),
    key: 'models',
    icon: renderIcon(ModelIcon),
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
  <n-layout class="h-[100dvh]">
    <n-layout-header v-if="!isStandaloneRoute" bordered class="h-14 flex items-center px-4 justify-between gap-4">
      <div class="flex items-center min-w-0">
        <router-link to="/gallery" class="text-base sm:text-lg font-bold tracking-tight no-underline text-inherit truncate">
          {{ appConfig.siteTitle }}
        </router-link>
      </div>

      <div class="hidden sm:flex flex-1 min-w-0 items-center justify-end gap-2">
        <n-menu mode="horizontal" :options="menuOptions" :value="String(route.name)" responsive />

        <div class="flex items-center pl-2 border-l border-gray-200 dark:border-neutral-800 gap-1.5">
          <n-dropdown trigger="click" :options="uploadOptions" @select="handleUploadMenu">
            <n-button size="small" secondary type="primary">
              <template #icon><n-icon><UploadIcon /></n-icon></template>
              上传
            </n-button>
          </n-dropdown>

          <n-tooltip trigger="hover">
            <template #trigger>
              <n-button circle quaternary size="small" @click="themeStore.toggleTheme" aria-label="切换主题">
                <template #icon>
                  <n-icon>
                    <MoonIcon v-if="themeStore.isDark" />
                    <SunIcon v-else />
                  </n-icon>
                </template>
              </n-button>
            </template>
            {{ themeStore.isDark ? '切换浅色模式' : '切换深色模式' }}
          </n-tooltip>

          <n-tooltip v-if="appConfig.passwordSet" trigger="hover">
            <template #trigger>
              <n-button circle quaternary size="small" @click="handleLogout" aria-label="退出登录">
                <template #icon><n-icon><LogoutIcon /></n-icon></template>
              </n-button>
            </template>
            退出登录
          </n-tooltip>
        </div>
      </div>

      <div class="sm:hidden flex items-center gap-1.5">
        <n-dropdown trigger="click" :options="uploadOptions" @select="handleUploadMenu">
          <n-button circle quaternary size="small" aria-label="上传图片">
            <template #icon><n-icon><UploadIcon /></n-icon></template>
          </n-button>
        </n-dropdown>
        <n-button circle quaternary size="small" @click="themeStore.toggleTheme" aria-label="切换主题">
          <template #icon>
            <n-icon>
              <MoonIcon v-if="themeStore.isDark" />
              <SunIcon v-else />
            </n-icon>
          </template>
        </n-button>
        <n-button v-if="appConfig.passwordSet" circle quaternary size="small" @click="handleLogout" aria-label="退出登录">
          <template #icon><n-icon><LogoutIcon /></n-icon></template>
        </n-button>
        <n-dropdown trigger="click" :options="menuOptions">
          <n-button text style="font-size: 20px" aria-label="导航菜单">
            <n-icon><MenuIcon /></n-icon>
          </n-button>
        </n-dropdown>
      </div>

      <input ref="fileInputRef" type="file" accept="image/*" multiple class="hidden" @change="handleFileSelect" />
      <input ref="folderInputRef" type="file" webkitdirectory directory multiple class="hidden" @change="handleFileSelect" />
    </n-layout-header>

    <n-layout-content
      class="bg-gray-50 dark:bg-neutral-950"
      :style="isStandaloneRoute ? 'height: 100dvh' : 'height: calc(100dvh - 56px)'"
    >
      <div class="h-full overflow-hidden">
        <router-view />
      </div>
    </n-layout-content>

    <UploadProgressDock v-if="!isStandaloneRoute" />
  </n-layout>
</template>
