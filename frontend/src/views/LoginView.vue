<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { NAlert, NButton, NCard, NFormItem, NIcon, NInput, NSpin } from 'naive-ui'
import {
  ArrowForwardOutline,
  CheckmarkCircleOutline,
  LockClosedOutline,
  LogInOutline,
  SettingsOutline,
} from '@vicons/ionicons5'
import { authApi } from '../api/auth'
import { extractErrorMessage } from '../api/client'
import { useAppConfigStore } from '../stores/appConfig'

const router = useRouter()
const appConfig = useAppConfigStore()

const password = ref('')
const confirmPassword = ref('')
const error = ref('')
const loading = ref(false)
const ready = ref(false)

const isSetup = computed(() => !appConfig.initialized)

onMounted(async () => {
  const status = await appConfig.refreshStatus()
  if (!status) error.value = '无法连接到服务器'
  ready.value = true
})

async function handleLogin() {
  error.value = ''
  loading.value = true
  try {
    const res = await authApi.login(password.value)
    if (res.token) localStorage.setItem('token', res.token)
    await appConfig.refreshStatus()
    router.replace('/gallery')
  } catch (err) {
    error.value = extractErrorMessage(err, '密码错误')
  } finally {
    loading.value = false
  }
}

async function handleSetup(skip = false) {
  error.value = ''
  const pwd = skip ? '' : password.value
  if (!skip && pwd !== confirmPassword.value) {
    error.value = '两次输入的密码不一致'
    return
  }
  loading.value = true
  try {
    const res = await authApi.setup(pwd)
    if (res.token) localStorage.setItem('token', res.token)
    await appConfig.refreshStatus()
    router.replace('/gallery')
  } catch (err) {
    error.value = extractErrorMessage(err, '初始化失败')
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="h-screen w-full flex items-center justify-center bg-gray-50 dark:bg-neutral-950 p-4">
    <n-card class="w-full max-w-md shadow-lg" size="large" bordered>
      <template #header>
        <div class="text-center">
          <h1 class="text-2xl font-bold">{{ isSetup ? '初始化设置' : '欢迎回来' }}</h1>
          <p class="mt-1 text-xs font-normal text-gray-500">{{ appConfig.siteTitle }}</p>
        </div>
      </template>

      <div v-if="!ready" class="flex flex-col items-center justify-center py-8">
        <n-spin size="large" />
        <p class="mt-4 text-gray-500">加载中...</p>
      </div>

      <div v-else>
        <n-alert v-if="error" type="error" class="mb-5" closable :on-close="() => (error = '')">
          {{ error }}
        </n-alert>

        <form @submit.prevent="isSetup ? handleSetup(false) : handleLogin()">
          <n-form-item :label="isSetup ? '设置密码' : '密码'">
            <n-input
              v-model:value="password"
              type="password"
              placeholder="请输入密码"
              show-password-on="click"
              :disabled="loading"
              autofocus
            >
              <template #prefix><n-icon :component="LockClosedOutline" /></template>
            </n-input>
          </n-form-item>

          <n-form-item v-if="isSetup" label="确认密码">
            <n-input
              v-model:value="confirmPassword"
              type="password"
              placeholder="请再次输入密码"
              show-password-on="click"
              :disabled="loading"
            >
              <template #prefix><n-icon :component="CheckmarkCircleOutline" /></template>
            </n-input>
          </n-form-item>

          <div v-if="isSetup" class="mt-4 grid grid-cols-2 gap-4">
            <n-button type="primary" :loading="loading" attr-type="submit" block>
              <template #icon><n-icon :component="SettingsOutline" /></template>
              完成设置
            </n-button>
            <n-button :loading="loading" attr-type="button" block @click="handleSetup(true)">
              <template #icon><n-icon :component="ArrowForwardOutline" /></template>
              跳过
            </n-button>
          </div>

          <div v-else class="mt-4">
            <n-button attr-type="submit" type="primary" block :loading="loading">
              <template #icon><n-icon :component="LogInOutline" /></template>
              立即登录
            </n-button>
          </div>
        </form>
      </div>
    </n-card>
  </div>
</template>
