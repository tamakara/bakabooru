<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { NAlert, NButton, NCard, NIcon, NInput, NProgress, NSpace, NSpin, NTag, NText, useMessage } from 'naive-ui'
import { CheckmarkCircleOutline, KeyOutline, RefreshOutline } from '@vicons/ionicons5'
import { modelsApi, type BootstrapModelItemDto } from '../api/models'
import { extractErrorMessage } from '../api/client'
import { useAppConfigStore } from '../stores/appConfig'

const router = useRouter()
const message = useMessage()
const queryClient = useQueryClient()
const appConfig = useAppConfigStore()

const hfTokenInput = ref('')
const retrying = ref(false)
let backendPollTimer: ReturnType<typeof setInterval> | null = null

function checkBackendAndRoute() {
  if (!appConfig.backendReachable) return
  const hasToken = !!localStorage.getItem('token')
  const needsAuth = !appConfig.initialized || (appConfig.passwordSet && !hasToken)
  if (needsAuth) {
    router.replace('/login')
  } else if (appConfig.systemReady) {
    router.replace('/gallery')
  }
}

async function pollBackendUntilReady() {
  const res = await appConfig.refreshStatus()
  if (res) {
    if (backendPollTimer) {
      clearInterval(backendPollTimer)
      backendPollTimer = null
    }
    checkBackendAndRoute()
  }
}

onMounted(() => {
  if (!appConfig.backendReachable) {
    backendPollTimer = setInterval(pollBackendUntilReady, 1000)
  } else {
    checkBackendAndRoute()
  }
})

onUnmounted(() => {
  if (backendPollTimer) {
    clearInterval(backendPollTimer)
    backendPollTimer = null
  }
})

const canPollBootstrap = computed(() => {
  if (!appConfig.backendReachable) return false
  const hasToken = !!localStorage.getItem('token')
  const needsAuth = !appConfig.initialized || (appConfig.passwordSet && !hasToken)
  return !needsAuth
})

const { data: status, isError } = useQuery({
  queryKey: ['bootstrap-status'],
  queryFn: modelsApi.bootstrapStatus,
  enabled: canPollBootstrap,
  refetchInterval: (query) => {
    const val = query.state.data
    if (val?.ready) return false
    if (val?.phase === 'FAILED') return 5000
    return 1000
  },
  retry: 1,
})

watch(
  () => status.value?.ready,
  (isReady) => {
    if (isReady) {
      appConfig.setSystemReady(true)
      router.replace('/gallery')
    }
  },
  { immediate: true },
)

const phaseTitle = computed(() => {
  if (!appConfig.backendReachable) return '正在启动核心服务...'
  if (isError.value && !status.value) return '正在连接后端服务...'
  switch (status.value?.phase) {
    case 'CONNECTING':
    case 'WAITING_SETUP':
      return '正在连接推理服务...'
    case 'DOWNLOADING':
      return '正在下载内置 AI 模型'
    case 'LOADING':
      return '正在加载模型到计算设备'
    case 'READY':
      return '准备就绪，正在进入系统...'
    case 'FAILED':
      return '模型启动未完成'
    default:
      return '正在启动系统...'
  }
})

const phaseSubtitle = computed(() => {
  if (!appConfig.backendReachable) {
    return '后端核心服务与数据库正在初始化，通常需要 5~10 秒，就绪后将自动继续。'
  }
  switch (status.value?.phase) {
    case 'DOWNLOADING':
      return '首次启动需自动下载语义检索与自动标签模型，下载并加载完成后将自动进入图库。'
    case 'LOADING':
      return '模型权重已就绪，正在初始化 ONNX 推理引擎并载入显存，请稍候...'
    case 'FAILED':
      return '部分模型下载或加载失败，修复配置后点击重试即可继续。'
    case 'READY':
      return '所有模型均已就绪。'
    default:
      return '正在检查推理引擎与本地模型缓存状态...'
  }
})

const needsTokenInput = computed(() => {
  if (!status.value || status.value.phase !== 'FAILED') return false
  if (!status.value.hasHfToken) return true
  return status.value.models.some(
    (m) => m.requiresAuth && m.state !== 'READY' && Boolean(m.errorMessage),
  )
})

function formatMB(bytes: number) {
  if (!bytes || bytes <= 0) return '0 MB'
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`
}

function modelStatusTag(model: BootstrapModelItemDto): { label: string; type: 'default' | 'info' | 'success' | 'error' } {
  if (model.loaded) return { label: '已就绪', type: 'success' }
  if (model.loadState === 'LOADING') return { label: '加载显存中...', type: 'info' }
  if (model.state === 'DOWNLOADING') return { label: '下载中', type: 'info' }
  if (model.state === 'FAILED' || model.loadState === 'FAILED') return { label: '失败', type: 'error' }
  if (model.state === 'READY') return { label: '已下载 · 待加载', type: 'default' }
  return { label: '等待下载', type: 'default' }
}

async function handleRetry() {
  retrying.value = true
  try {
    const token = hfTokenInput.value.trim() || undefined
    await modelsApi.retryBootstrap(token)
    if (token) {
      hfTokenInput.value = ''
      message.success('Token 已保存，正在重试下载与加载')
    }
    await queryClient.invalidateQueries({ queryKey: ['bootstrap-status'] })
  } catch (err) {
    message.error(extractErrorMessage(err, '触发重试失败'))
  } finally {
    retrying.value = false
  }
}
</script>

<template>
  <div class="h-full w-full overflow-y-auto flex items-center justify-center bg-gray-50 dark:bg-neutral-950 p-4">
    <n-card class="w-full max-w-lg shadow-lg my-auto" size="large" bordered>
      <template #header>
        <div class="flex items-center justify-between gap-3">
          <div class="min-w-0">
            <h1 class="text-xl font-bold m-0 truncate">{{ phaseTitle }}</h1>
            <p class="mt-1 mb-0 text-xs font-normal text-gray-500 truncate">{{ appConfig.siteTitle }}</p>
          </div>
          <n-spin v-if="!appConfig.backendReachable || (status?.phase !== 'FAILED' && status?.phase !== 'READY')" size="small" />
          <n-icon v-else-if="status?.phase === 'READY'" :size="24" class="text-green-600" :component="CheckmarkCircleOutline" />
        </div>
      </template>

      <div class="space-y-4">
        <n-text depth="3" class="text-xs block leading-relaxed">{{ phaseSubtitle }}</n-text>

        <!-- 阶段一：等待后端服务就绪 -->
        <div
          v-if="!appConfig.backendReachable"
          class="rounded-md border border-gray-200 dark:border-neutral-800 divide-y divide-gray-200 dark:divide-neutral-800 text-xs"
        >
          <div class="px-3.5 py-2.5 flex items-center justify-between">
            <span class="font-medium">前端网关 (Nginx)</span>
            <n-tag size="tiny" type="success" :bordered="false">已就绪</n-tag>
          </div>
          <div class="px-3.5 py-2.5 flex items-center justify-between">
            <span class="font-medium">核心业务服务 (Spring Boot)</span>
            <n-tag size="tiny" type="info" :bordered="false">启动中...</n-tag>
          </div>
          <div class="px-3.5 py-2.5 flex items-center justify-between text-gray-400">
            <span>AI 推理引擎与模型加载</span>
            <n-tag size="tiny" :bordered="false">等待中</n-tag>
          </div>
        </div>

        <template v-else>
          <n-alert v-if="status?.phase === 'FAILED' && status.error" type="error" :bordered="false" class="text-xs">
            {{ status.error }}
          </n-alert>

          <!-- 阶段二：模型列表与实时进度 -->
          <div
            v-if="status?.models?.length"
            class="divide-y divide-gray-200 dark:divide-neutral-800 rounded-md border border-gray-200 dark:border-neutral-800"
          >
            <div v-for="model in status.models" :key="model.id" class="p-3.5 space-y-2">
              <div class="flex items-center justify-between gap-2">
                <div class="min-w-0 flex items-center gap-2">
                  <span class="font-medium text-sm truncate">{{ model.name }}</span>
                  <n-text depth="3" class="text-xs shrink-0">{{ model.vramHint }}</n-text>
                </div>
                <n-tag size="tiny" :type="modelStatusTag(model).type" :bordered="modelStatusTag(model).type !== 'success'">
                  {{ modelStatusTag(model).label }}
                </n-tag>
              </div>

              <!-- 下载实时进度条（百分比不换行） -->
              <div v-if="model.state === 'DOWNLOADING'" class="space-y-1.5">
                <div class="flex items-center gap-2.5">
                  <n-progress
                    type="line"
                    :percentage="model.downloadProgress"
                    :height="6"
                    :show-indicator="false"
                    class="flex-1"
                  />
                  <span class="shrink-0 whitespace-nowrap tabular-nums text-xs text-gray-500">
                    {{ model.downloadProgress.toFixed(1) }}%
                  </span>
                </div>
                <div class="flex items-center justify-between gap-2 text-xs text-gray-500">
                  <span class="truncate">{{ model.currentFile || '正在获取文件列表...' }}</span>
                  <span v-if="model.totalBytes > 0" class="shrink-0 whitespace-nowrap tabular-nums">
                    {{ formatMB(model.downloadedBytes) }} / {{ formatMB(model.totalBytes) }}
                  </span>
                </div>
              </div>

              <!-- 显存加载状态 -->
              <div v-else-if="model.loadState === 'LOADING'" class="flex items-center gap-2 text-xs text-gray-500">
                <n-spin :size="14" />
                <span>正在初始化 ONNX 会话并加载至计算设备，约需 10~20 秒...</span>
              </div>

              <!-- 单模型失败原因 -->
              <n-alert v-if="model.errorMessage" type="error" :bordered="false" class="text-xs">
                {{ model.errorMessage }}
              </n-alert>
            </div>
          </div>

          <div v-else-if="status?.phase !== 'FAILED'" class="flex flex-col items-center justify-center py-6 gap-3">
            <n-spin size="medium" />
            <n-text depth="3" class="text-xs">等待推理引擎响应...</n-text>
          </div>

          <!-- 失败时的快速修复与重试区 -->
          <div v-if="status?.phase === 'FAILED'" class="space-y-3 pt-1">
            <div v-if="needsTokenInput" class="space-y-1.5">
              <n-text depth="2" class="text-xs font-medium block">更新 Hugging Face Token（只读）</n-text>
              <n-input
                v-model:value="hfTokenInput"
                type="password"
                show-password-on="click"
                placeholder="hf_...（重新填写或更新只读 Token）"
                clearable
              >
                <template #prefix><n-icon :component="KeyOutline" /></template>
              </n-input>
              <n-text depth="3" class="text-xs block">
                请确保账号已在 Hugging Face 同意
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

            <n-space justify="end">
              <n-button type="primary" :loading="retrying" @click="handleRetry">
                <template #icon><n-icon :component="RefreshOutline" /></template>
                {{ hfTokenInput.trim() ? '保存 Token 并重试' : '重新尝试' }}
              </n-button>
            </n-space>
          </div>
        </template>
      </div>
    </n-card>
  </div>
</template>
