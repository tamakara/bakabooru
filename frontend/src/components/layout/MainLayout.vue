<script setup lang="ts">
import { computed, h } from 'vue'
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
} from 'naive-ui'
import {
  ArrowUpload24Regular as UploadIcon,
  Cube24Regular as ModelIcon,
  DoorArrowRight20Regular as LogoutIcon,
  Image24Regular as GalleryIcon,
  Navigation24Regular as MenuIcon,
  Settings24Regular as SettingsIcon,
  WeatherMoon24Regular as MoonIcon,
  WeatherSunny24Regular as SunIcon,
} from '@vicons/fluent'
import { useThemeStore } from '../../stores/theme'
import { useAppConfigStore } from '../../stores/appConfig'
import { useUploadStore } from '../../stores/upload'

const route = useRoute()
const router = useRouter()
const themeStore = useThemeStore()
const appConfig = useAppConfigStore()
const uploadStore = useUploadStore()

const isStandaloneRoute = computed(() => route.name === 'login' || route.name === 'boot')

function renderIcon(icon: unknown) {
  return () => h(NIcon, null, { default: () => h(icon as never) })
}

const menuOptions = computed<MenuOption[]>(() => [
  {
    label: () => h(RouterLink, { to: '/gallery' }, { default: () => '图库' }),
    key: 'gallery',
    icon: renderIcon(GalleryIcon),
  },
  {
    label: () =>
      h(
        RouterLink,
        { to: '/upload' },
        {
          default: () =>
            uploadStore.isUploading ? `上传 (${uploadStore.activeTotalCount})` : '上传',
        }
      ),
    key: 'upload',
    icon: renderIcon(UploadIcon),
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
])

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
    </n-layout-header>

    <n-layout-content
      class="bg-gray-50 dark:bg-neutral-950"
      :style="isStandaloneRoute ? 'height: 100dvh' : 'height: calc(100dvh - 56px)'"
    >
      <div class="h-full overflow-hidden">
        <router-view />
      </div>
    </n-layout-content>
  </n-layout>
</template>
