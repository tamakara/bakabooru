<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { NButton, NCard, NForm, NFormItem, NInput, useMessage } from 'naive-ui'
import { authApi } from '../api/auth'
import { extractErrorMessage } from '../api/client'
import { useAppConfigStore } from '../stores/appConfig'

const router = useRouter()
const message = useMessage()
const appConfig = useAppConfigStore()

const password = ref('')
const confirmPassword = ref('')
const loading = ref(false)

const isSetup = computed(() => !appConfig.initialized)

onMounted(async () => {
  await appConfig.refreshStatus()
})

async function handleSubmit() {
  if (isSetup.value && password.value !== confirmPassword.value) {
    message.error('两次输入的密码不一致')
    return
  }
  loading.value = true
  try {
    const res = isSetup.value
      ? await authApi.setup(password.value)
      : await authApi.login(password.value)
    if (res.token) {
      localStorage.setItem('token', res.token)
    }
    await appConfig.refreshStatus()
    message.success(isSetup.value ? '初始化完成' : '登录成功')
    router.replace('/gallery')
  } catch (err) {
    message.error(extractErrorMessage(err, isSetup.value ? '初始化失败' : '密码错误'))
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="flex h-full w-full items-center justify-center p-4">
    <n-card class="w-full max-w-sm shadow-lg" :title="isSetup ? `初始化 · ${appConfig.siteTitle}` : appConfig.siteTitle">
      <p class="mb-4 text-xs text-slate-500">
        {{ isSetup ? '首次启动请设置访问密码（留空则允许免密局域网直接访问）。' : '请输入访问密码以进入图库。' }}
      </p>
      <n-form label-placement="top" size="medium">
        <n-form-item :label="isSetup ? '访问密码（可选）' : '访问密码'">
          <n-input
            v-model:value="password"
            type="password"
            show-password-on="click"
            placeholder="请输入密码"
            @keydown.enter="handleSubmit"
          />
        </n-form-item>
        <n-form-item v-if="isSetup" label="确认密码">
          <n-input
            v-model:value="confirmPassword"
            type="password"
            show-password-on="click"
            placeholder="请再次输入密码"
            @keydown.enter="handleSubmit"
          />
        </n-form-item>
        <n-button type="primary" block :loading="loading" @click="handleSubmit">
          {{ isSetup ? '完成初始化并进入' : '登录' }}
        </n-button>
      </n-form>
    </n-card>
  </div>
</template>
