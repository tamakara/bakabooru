<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useMutation, useQuery, useQueryClient } from '@tanstack/vue-query'
import {
  NAlert,
  NButton,
  NCard,
  NPopconfirm,
  NProgress,
  NScrollbar,
  NSpace,
  NSpin,
  NTag,
  NText,
  useMessage,
  useNotification,
} from 'naive-ui'
import { modelsApi, type ModelCardDto, type ModelOverviewDto } from '../api/models'
import { analysisApi } from '../api/analysis'
import { extractErrorMessage } from '../api/client'

const message = useMessage()
const notification = useNotification()
const queryClient = useQueryClient()
const busyIds = ref<Set<string>>(new Set())
const prevActivating = ref<Record<string, string>>({})

function setBusy(id: string, busy: boolean) {
  const next = new Set(busyIds.value)
  if (busy) next.add(id)
  else next.delete(id)
  busyIds.value = next
}

const { data: overview, isLoading, isError, refetch } = useQuery({
  queryKey: ['models-overview'],
  queryFn: modelsApi.overview,
  refetchInterval: (query) => {
    const list = query.state.data?.models ?? []
    const busy = list.some(
      (m) => m.activating || m.state === 'DOWNLOADING' || m.loadState === 'LOADING' || m.computing || m.pendingJobs > 0
    )
    return busy ? 1500 : 4000
  },
  retry: 1,
})

const runtime = computed(() => overview.value?.runtime ?? null)
const models = computed(() => overview.value?.models ?? [])

watch(
  models,
  (list) => {
    const tracked = { ...prevActivating.value }
    for (const m of list) {
      if (m.activating) {
        tracked[m.id] = m.name
      } else if (m.id in tracked) {
        delete tracked[m.id]
        if (m.active && m.loadState === 'LOADED') {
          notification.success({
            title: '模型已启用',
            content: `${m.name} 已完成加载并就绪`,
            duration: 4000,
          })
        } else if (m.loadState === 'FAILED' || m.loadError) {
          notification.error({
            title: '模型启动失败',
            content: `${m.name}：${m.loadError || '请检查推理服务日志'}`,
            duration: 6000,
          })
        }
      }
    }
    prevActivating.value = tracked
  },
  { immediate: true }
)

const embeddingModels = computed(() => models.value.filter((m) => m.type === 'EMBEDDING'))
const taggerModels = computed(() => models.value.filter((m) => m.type === 'TAGGER'))
const activeEmbedding = computed(() => embeddingModels.value.find((m) => m.active) ?? null)
const activeTagger = computed(() => taggerModels.value.find((m) => m.active) ?? null)
const hasActivatingModel = computed(() => models.value.some((m) => m.activating))

const missingVectorCount = computed(() =>
  activeEmbedding.value ? Math.max(0, activeEmbedding.value.totalImageCount - activeEmbedding.value.indexedImageCount) : 0
)
const missingTagCount = computed(() =>
  activeTagger.value ? Math.max(0, activeTagger.value.totalImageCount - activeTagger.value.indexedImageCount) : 0
)

const totalQueueActive = computed(() =>
  models.value.reduce((sum, m) => sum + m.runningJobs + m.pendingJobs + m.activeRequests, 0)
)
const totalFailedJobs = computed(() => models.value.reduce((sum, m) => sum + m.failedJobs, 0))

const vramPercent = computed(() => {
  if (!runtime.value || runtime.value.vramTotalBytes <= 0) return 0
  return Math.min(100, Math.round((runtime.value.vramUsedBytes / runtime.value.vramTotalBytes) * 100))
})

function formatBytes(bytes: number) {
  if (!bytes || bytes <= 0) return '0 B'
  const gb = bytes / 1024 / 1024 / 1024
  if (gb >= 1) return `${gb.toFixed(2)} GB`
  const mb = bytes / 1024 / 1024
  if (mb >= 1) return `${mb.toFixed(1)} MB`
  return `${(bytes / 1024).toFixed(0)} KB`
}

function hasOtherActivating(items: ModelCardDto[], currentId: string) {
  return items.some((item) => item.activating && item.id !== currentId)
}

function patchCardCache(updated: ModelCardDto) {
  queryClient.setQueryData<ModelOverviewDto>(['models-overview'], (old) => {
    if (!old) return old
    return {
      ...old,
      models: old.models.map((item) => {
        if (item.id === updated.id) return updated
        if (updated.active && item.type === updated.type) return { ...item, active: false }
        return item
      }),
    }
  })
}

async function handleDownload(model: ModelCardDto) {
  setBusy(model.id, true)
  try {
    const updated = await modelsApi.download(model.id)
    patchCardCache(updated)
    await queryClient.invalidateQueries({ queryKey: ['models-overview'] })
    message.info(`已开始后台下载 ${model.name}`)
  } catch (err) {
    message.error(extractErrorMessage(err, '下载失败'))
  } finally {
    setBusy(model.id, false)
  }
}

async function handleEnable(model: ModelCardDto) {
  setBusy(model.id, true)
  try {
    const updated = await modelsApi.enable(model.id)
    patchCardCache(updated)
    if (updated.activating) {
      prevActivating.value = { ...prevActivating.value, [model.id]: model.name }
      message.info(`正在启动 ${model.name}，加载完成后自动切换`)
    } else if (updated.active) {
      notification.success({
        title: '模型已启用',
        content: `已启用 ${model.name}`,
        duration: 3500,
      })
    }
    await queryClient.invalidateQueries({ queryKey: ['models-overview'] })
  } catch (err) {
    message.error(extractErrorMessage(err, '启动模型失败'))
  } finally {
    setBusy(model.id, false)
  }
}

async function handleDisable(model: ModelCardDto) {
  setBusy(model.id, true)
  try {
    const updated = await modelsApi.disable(model.id)
    patchCardCache(updated)
    await queryClient.invalidateQueries({ queryKey: ['models-overview'] })
    message.info(`已停用 ${model.name} 并释放显存`)
  } catch (err) {
    message.error(extractErrorMessage(err, '停用失败'))
  } finally {
    setBusy(model.id, false)
  }
}

async function handleDelete(model: ModelCardDto) {
  setBusy(model.id, true)
  try {
    const updated = await modelsApi.delete(model.id)
    patchCardCache(updated)
    await queryClient.invalidateQueries({ queryKey: ['models-overview'] })
    message.success(`已清除 ${model.name} 本地权重文件`)
  } catch (err) {
    message.error(extractErrorMessage(err, '删除缓存失败'))
  } finally {
    setBusy(model.id, false)
  }
}

const backfillVectorsMutation = useMutation({
  mutationFn: () => analysisApi.backfillVectors(activeEmbedding.value?.id),
  onSuccess: async (res) => {
    await queryClient.invalidateQueries({ queryKey: ['models-overview'] })
    await queryClient.invalidateQueries({ queryKey: ['analysis-summary'] })
    message.success(`已为 ${res.enqueued} 张图片加入向量索引队列`)
  },
  onError: (err) => message.error(extractErrorMessage(err, '提交补全任务失败')),
})

const backfillTagsMutation = useMutation({
  mutationFn: () => analysisApi.backfillTags(activeTagger.value?.id),
  onSuccess: async (res) => {
    await queryClient.invalidateQueries({ queryKey: ['models-overview'] })
    await queryClient.invalidateQueries({ queryKey: ['analysis-summary'] })
    message.success(`已为 ${res.enqueued} 张图片加入自动标签队列`)
  },
  onError: (err) => message.error(extractErrorMessage(err, '提交补全任务失败')),
})

const retryFailedMutation = useMutation({
  mutationFn: analysisApi.retryFailed,
  onSuccess: async (res) => {
    await queryClient.invalidateQueries({ queryKey: ['models-overview'] })
    await queryClient.invalidateQueries({ queryKey: ['analysis-summary'] })
    message.success(`已重新入队 ${res.retried} 个失败任务`)
  },
  onError: (err) => message.error(extractErrorMessage(err, '重试失败任务异常')),
})

const sections = computed(() => [
  {
    title: '语义检索模型',
    subtitle: '用于自然语言搜图、以图搜图与相似图查找',
    items: embeddingModels.value,
  },
  {
    title: '自动标签模型',
    subtitle: '用于自动识别图像主体与属性并生成结构化标签',
    items: taggerModels.value,
  },
])
</script>

<template>
  <n-scrollbar class="h-full">
    <main class="mx-auto max-w-4xl space-y-4 p-4 sm:p-6">
      <div class="flex flex-wrap items-baseline justify-between gap-2">
        <div>
          <h1 class="text-lg font-semibold m-0">模型管理</h1>
          <n-text depth="3" class="text-xs mt-1 block">查看模型运行状态、分析队列与资源占用，支持独立启停</n-text>
        </div>
        <n-button v-if="totalFailedJobs > 0" size="tiny" type="warning" secondary :loading="retryFailedMutation.isPending.value" @click="retryFailedMutation.mutate()">
          重试全部失败任务 ({{ totalFailedJobs }})
        </n-button>
      </div>

      <n-alert v-if="(isError || (runtime && !runtime.reachable)) && !hasActivatingModel" type="warning" title="推理服务未连接">
        <div class="flex items-center justify-between gap-2">
          <span>无法连接推理引擎（图库浏览与关键词检索仍可正常使用）。</span>
          <n-button size="tiny" @click="refetch()">重试</n-button>
        </div>
      </n-alert>

      <!-- 运行时硬件与资源总览 -->
      <n-card v-if="runtime" size="small">
        <div class="grid grid-cols-1 sm:grid-cols-3 gap-4">
          <div class="space-y-1">
            <n-text depth="3" class="text-xs block">推理设备</n-text>
            <div class="flex items-center gap-2 min-w-0">
              <n-tag size="tiny" :type="runtime.device === 'cuda' ? 'success' : 'default'">
                {{ runtime.device.toUpperCase() }}
              </n-tag>
              <span class="text-sm font-medium truncate">
                {{ runtime.gpuName || (runtime.device === 'cuda' ? 'NVIDIA GPU' : 'CPU 推理') }}
              </span>
            </div>
          </div>

          <div class="space-y-1">
            <div class="flex items-center justify-between text-xs">
              <n-text depth="3">{{ runtime.vramTotalBytes > 0 ? '显存占用' : '推理进程内存' }}</n-text>
              <span class="tabular-nums font-medium">
                <template v-if="runtime.vramTotalBytes > 0">
                  {{ formatBytes(runtime.vramUsedBytes) }} / {{ formatBytes(runtime.vramTotalBytes) }}
                </template>
                <template v-else>
                  {{ runtime.processRssBytes > 0 ? formatBytes(runtime.processRssBytes) : '-' }}
                </template>
              </span>
            </div>
            <n-progress
              v-if="runtime.vramTotalBytes > 0"
              type="line"
              :percentage="vramPercent"
              :height="6"
              :show-indicator="false"
              :status="vramPercent >= 88 ? 'warning' : 'success'"
            />
            <n-text v-else depth="3" class="text-xs block">CPU 模式运行中</n-text>
          </div>

          <div class="space-y-1">
            <n-text depth="3" class="text-xs block">本地权重与队列</n-text>
            <div class="flex items-center justify-between gap-2 text-sm">
              <span class="font-medium tabular-nums">磁盘 {{ formatBytes(runtime.totalDiskBytes) }}</span>
              <n-tag size="tiny" :type="totalQueueActive > 0 ? 'info' : 'default'" :bordered="false">
                {{ totalQueueActive > 0 ? `计算中 · ${totalQueueActive}` : '队列空闲' }}
              </n-tag>
            </div>
          </div>
        </div>
      </n-card>

      <!-- 缺失索引/标签补全提示 -->
      <div v-if="(activeEmbedding && missingVectorCount > 0) || (activeTagger && missingTagCount > 0)" class="space-y-2">
        <n-alert v-if="activeEmbedding && missingVectorCount > 0" type="info">
          <div class="flex flex-wrap items-center justify-between gap-2">
            <span>
              语义模型 <strong>{{ activeEmbedding.name }}</strong>：还有
              <strong class="tabular-nums">{{ missingVectorCount }} / {{ activeEmbedding.totalImageCount }}</strong> 张图片未建立向量索引。
            </span>
            <n-button size="tiny" type="primary" secondary :loading="backfillVectorsMutation.isPending.value" @click="backfillVectorsMutation.mutate()">
              补全向量索引
            </n-button>
          </div>
        </n-alert>

        <n-alert v-if="activeTagger && missingTagCount > 0" type="info">
          <div class="flex flex-wrap items-center justify-between gap-2">
            <span>
              标签模型 <strong>{{ activeTagger.name }}</strong>：还有
              <strong class="tabular-nums">{{ missingTagCount }} / {{ activeTagger.totalImageCount }}</strong> 张图片尚未生成自动标签。
            </span>
            <n-button size="tiny" type="primary" secondary :loading="backfillTagsMutation.isPending.value" @click="backfillTagsMutation.mutate()">
              补全自动标签
            </n-button>
          </div>
        </n-alert>
      </div>

      <!-- 模型分类列表 -->
      <n-spin :show="isLoading && !models.length">
        <div class="space-y-4">
          <n-card v-for="section in sections" :key="section.title" size="small">
            <template #header>
              <div class="flex flex-wrap items-baseline justify-between gap-2">
                <span class="text-sm font-semibold">{{ section.title }}</span>
                <n-text depth="3" class="text-xs font-normal">{{ section.subtitle }}</n-text>
              </div>
            </template>

            <div class="divide-y divide-gray-200 dark:divide-neutral-800">
              <div v-for="model in section.items" :key="model.id" class="py-3.5 first:pt-0 last:pb-0 space-y-3">
                <div class="flex flex-wrap items-start justify-between gap-3">
                  <div class="min-w-0 flex-1 space-y-1">
                    <div class="flex flex-wrap items-center gap-2">
                      <span class="font-medium text-sm">{{ model.name }}</span>

                      <n-tag v-if="model.active" size="tiny" type="success">当前启用</n-tag>
                      <n-tag v-if="model.activating" size="tiny" type="info">启动中...</n-tag>
                      <n-tag v-else-if="model.computing" size="tiny" type="info">计算中</n-tag>
                      <n-tag v-else-if="model.active && model.loadState === 'LOADED'" size="tiny" :bordered="false" type="success">
                        已就绪
                      </n-tag>
                      <n-tag v-else-if="model.loadState === 'FAILED'" size="tiny" type="error">启动失败</n-tag>
                      <n-tag v-else-if="!model.active && model.state === 'READY'" size="tiny" :bordered="false">已下载</n-tag>
                      <n-tag v-else-if="model.state === 'DOWNLOADING'" size="tiny" type="info">下载中</n-tag>
                      <n-tag v-else-if="model.state === 'FAILED'" size="tiny" type="error">下载失败</n-tag>
                      <n-tag v-else-if="!model.active" size="tiny" :bordered="false">未下载</n-tag>
                    </div>

                    <n-text depth="3" class="text-xs block">{{ model.description }}</n-text>

                    <div class="flex flex-wrap items-center gap-2 pt-0.5 text-xs text-gray-500">
                      <span>{{ model.languages.join(' / ') }}</span>
                      <template v-if="model.dimension">
                        <span>·</span>
                        <span>{{ model.dimension }} 维</span>
                      </template>
                      <span>·</span>
                      <a
                        :href="model.huggingFaceUrl"
                        target="_blank"
                        rel="noopener noreferrer"
                        class="text-blue-600 dark:text-blue-400 hover:underline"
                      >
                        Hugging Face
                      </a>
                    </div>
                  </div>

                  <n-space size="small" align="center" :wrap="false" class="shrink-0">
                    <n-button
                      v-if="model.state === 'NOT_INSTALLED' || model.state === 'FAILED'"
                      size="small"
                      type="primary"
                      secondary
                      class="w-[88px]"
                      :loading="busyIds.has(model.id)"
                      @click="handleDownload(model)"
                    >
                      {{ model.state === 'FAILED' ? '重试下载' : '下载' }}
                    </n-button>

                    <n-button
                      v-else-if="model.activating"
                      size="small"
                      type="primary"
                      class="w-[88px]"
                      loading
                      disabled
                    >
                      启动中
                    </n-button>

                    <n-button
                      v-else-if="model.state === 'READY' && (!model.active || model.loadState === 'FAILED')"
                      size="small"
                      type="primary"
                      class="w-[88px]"
                      :loading="busyIds.has(model.id)"
                      :disabled="hasOtherActivating(section.items, model.id)"
                      @click="handleEnable(model)"
                    >
                      {{ model.loadState === 'FAILED' ? '重试启动' : '启用' }}
                    </n-button>

                    <n-button
                      v-else-if="model.active"
                      size="small"
                      secondary
                      class="w-[88px]"
                      :loading="busyIds.has(model.id)"
                      :disabled="hasOtherActivating(section.items, model.id)"
                      @click="handleDisable(model)"
                    >
                      停用
                    </n-button>

                    <n-popconfirm
                      v-if="model.state === 'READY'"
                      :disabled="model.activating || busyIds.has(model.id)"
                      @positive-click="handleDelete(model)"
                    >
                      <template #trigger>
                        <n-button
                          size="small"
                          quaternary
                          type="error"
                          :disabled="model.activating || busyIds.has(model.id)"
                        >
                          删除缓存
                        </n-button>
                      </template>
                      仅删除本地模型权重文件，保留已生成的向量和标签。
                    </n-popconfirm>
                  </n-space>
                </div>

                <!-- 运行状态、任务队列与资源占用指标 -->
                <div class="grid grid-cols-2 sm:grid-cols-4 gap-2.5 rounded-md bg-gray-50 dark:bg-neutral-900/70 border border-gray-200/80 dark:border-neutral-800 px-3 py-2 text-xs">
                  <div class="space-y-0.5">
                    <n-text depth="3" class="text-[11px] block">运行状态</n-text>
                    <div class="flex items-center gap-1.5 font-medium">
                      <span
                        class="h-2 w-2 rounded-full shrink-0"
                        :class="
                          model.computing
                            ? 'bg-emerald-500 animate-pulse'
                            : model.loaded
                              ? 'bg-emerald-500'
                              : 'bg-gray-400'
                        "
                      />
                      <span>
                        {{
                          model.computing
                            ? `计算中${model.activeRequests > 0 ? ` (${model.activeRequests})` : ''}`
                            : model.loaded
                              ? '空闲待命'
                              : '未加载'
                        }}
                      </span>
                    </div>
                  </div>

                  <div class="space-y-0.5">
                    <n-text depth="3" class="text-[11px] block">分析队列</n-text>
                    <div class="font-medium tabular-nums">
                      <span>运行 {{ model.runningJobs }} · 排队 {{ model.pendingJobs }}</span>
                      <span v-if="model.failedJobs > 0" class="text-red-500 ml-1">· 失败 {{ model.failedJobs }}</span>
                    </div>
                  </div>

                  <div class="space-y-0.5">
                    <n-text depth="3" class="text-[11px] block">显存 / 内存</n-text>
                    <div class="font-medium tabular-nums">
                      <template v-if="model.loaded">
                        {{ model.runtimeMemoryBytes > 0 ? formatBytes(model.runtimeMemoryBytes) : model.vramHint }}
                      </template>
                      <template v-else>
                        未占用（约 {{ model.vramHint }}）
                      </template>
                    </div>
                  </div>

                  <div class="space-y-0.5">
                    <n-text depth="3" class="text-[11px] block">模型文件 · 覆盖率</n-text>
                    <div class="font-medium tabular-nums">
                      <span>{{ model.diskBytes > 0 ? formatBytes(model.diskBytes) : '未下载' }}</span>
                      <template v-if="model.totalImageCount > 0">
                        <span class="text-gray-400 mx-1">·</span>
                        <span>{{ model.indexedImageCount }}/{{ model.totalImageCount }}</span>
                      </template>
                    </div>
                  </div>
                </div>

                <!-- 实时下载进度 -->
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
                      {{ formatBytes(model.downloadedBytes) }} / {{ formatBytes(model.totalBytes) }}
                    </span>
                  </div>
                </div>

                <!-- 错误提示 -->
                <n-alert v-if="!model.activating && (model.errorMessage || model.loadError)" type="error" :bordered="false" class="text-xs">
                  {{ model.loadError || model.errorMessage }}
                </n-alert>
              </div>
            </div>
          </n-card>
        </div>
      </n-spin>
    </main>
  </n-scrollbar>
</template>
