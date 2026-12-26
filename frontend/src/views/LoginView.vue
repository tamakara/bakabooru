<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { NAlert, NButton, NCard, NForm, NFormItem, NIcon, NInput, NSpin, NText } from 'naive-ui'
import {
  CheckmarkCircleOutline,
  KeyOutline,
  LockClosedOutline,
  LogInOutline,
  RocketOutline,
} from '@vicons/ionicons5'
import { authApi } from '../api/auth'
import { extractErrorMessage } from '../api/client'
import { useAppConfigStore } from '../stores/appConfig'

const router = useRouter()
const appConfig = useAppConfigStore()

const password = ref('')
const confirmPassword = ref('')
const hfToken = ref('')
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
    const status = await appConfig.refreshStatus()
    router.replace(status?.systemReady ? '/gallery' : '/boot')
  } catch (err) {
    error.value = extractErrorMessage(err, '密码错误')
  } finally {
    loading.value = false
  }
}

async function handleSetup() {
  error.value = ''
  const pwd = password.value.trim()
  if (pwd && pwd !== confirmPassword.value.trim()) {
    error.value = '两次输入的密码不一致'
    return
  }
  const token = hfToken.value.trim()
  if (!token) {
    error.value = '请填写 Hugging Face Token（只读），用于自动下载内置 AI 模型'
    return
  }
  loading.value = true
  try {
    const res = await authApi.setup(pwd, token)
    if (res.token) localStorage.setItem('token', res.token)
    await appConfig.refreshStatus()
    router.replace('/boot')
  } catch (err) {
    error.value = extractErrorMessage(err, '初始化失败')
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="h-full w-full overflow-y-auto flex items-center justify-center bg-gray-50 dark:bg-neutral-950 p-4">
    <n-card class="w-full max-w-md shadow-lg my-auto" size="large" bordered>
      <template #header>
        <div class="text-center">
          <h1 class="text-2xl font-bold m-0">{{ isSetup ? '欢迎使用 · 初始化配置' : '欢迎回来' }}</h1>
          <p class="mt-1 mb-0 text-xs font-normal text-gray-500">{{ appConfig.siteTitle }}</p>
        </div>
      </template>

      <div v-if="!ready" class="flex flex-col items-center justify-center py-8">
        <n-spin size="large" />
        <p class="mt-4 text-gray-500">连接服务中...</p>
      </div>

      <div v-else>
        <n-alert v-if="error" type="error" class="mb-4" closable :on-close="() => (error = '')">
          {{ error }}
        </n-alert>

        <n-form label-placement="top" :show-feedback="false" @submit.prevent="isSetup ? handleSetup() : handleLogin()">
          <div class="space-y-4">
            <n-form-item :label="isSetup ? '访问密码（可选，留空表示免密访问）' : '密码'">
              <n-input
                v-model:value="password"
                type="password"
                :placeholder="isSetup ? '留空则无需登录密码' : '请输入密码'"
                show-password-on="click"
                :disabled="loading"
                autofocus
              >
                <template #prefix><n-icon :component="LockClosedOutline" /></template>
              </n-input>
            </n-form-item>

            <n-form-item v-if="isSetup && password.trim().length > 0" label="确认密码">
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

            <n-form-item v-if="isSetup" label="Hugging Face Token（必填）">
              <div class="w-full space-y-1.5">
                <n-input
                  v-model:value="hfToken"
                  type="password"
                  placeholder="hf_...（建议使用 Read 只读 Token）"
                  show-password-on="click"
                  :disabled="loading"
                >
                  <template #prefix><n-icon :component="KeyOutline" /></template>
                </n-input>
                <n-text depth="3" class="text-xs block leading-relaxed">
                  用于自动下载内置语义检索与标签模型，请确保账号已在 Hugging Face 同意
                  <a
                    href="https://huggingface.co/cella110n/cl_tagger_v2"
                    target="_blank"
                    rel="noopener noreferrer"
                    class="text-blue-600 dark:text-blue-400 hover:underline"
                  >
                    CL Tagger v2 协议
                  </a>。
                </n-text>
              </div>
            </n-form-item>

            <div class="pt-1">
              <n-button attr-type="submit" type="primary" block :loading="loading">
                <template #icon>
                  <n-icon :component="isSetup ? RocketOutline : LogInOutline" />
                </template>
                {{ isSetup ? '完成配置并启动系统' : '立即登录' }}
              </n-button>
            </div>
          </div>
        </n-form>
      </div>
    </n-card>
  </div>
</template>
