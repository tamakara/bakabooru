<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import {
  NAlert,
  NButton,
  NCard,
  NProgress,
  NScrollbar,
  NSpin,
  NTag,
  NText,
  useMessage,
  useNotification,
} from 'naive-ui'
import { modelsApi, type ModelCardDto, type ModelOverviewDto } from '../api/models'
import { extractErrorMessage } from '../api/client'
import ModelCapabilityCard from '../components/models/ModelCapabilityCard.vue'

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
const hasActivatingModel = computed(() => models.value.some((m) => m.activating))

const totalQueueActive = computed(() =>
  models.value.reduce((sum, m) => sum + m.runningJobs + m.pendingJobs + m.activeRequests, 0)
)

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
</script>

<template>
  <n-scrollbar class="h-full">
    <main class="mx-auto w-full max-w-5xl min-w-0 space-y-4 p-3.5 sm:p-6 box-border">
      <div>
        <h1 class="text-lg font-semibold m-0">模型与计算</h1>
        <n-text depth="3" class="text-xs mt-1 block">
          按能力切换与管理 AI 模型，实时查看显存资源占用、整体计算进度与图片任务队列
        </n-text>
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
            <n-text depth="3" class="text-xs block">本地权重与总队列</n-text>
            <div class="flex items-center justify-between gap-2 text-sm">
              <span class="font-medium tabular-nums">磁盘 {{ formatBytes(runtime.totalDiskBytes) }}</span>
              <n-tag size="tiny" :type="totalQueueActive > 0 ? 'info' : 'default'" :bordered="false">
                {{ totalQueueActive > 0 ? `计算中 · ${totalQueueActive}` : '队列空闲' }}
              </n-tag>
            </div>
          </div>
        </div>
      </n-card>

      <!-- 按能力划分的模型卡片（内置下拉切换 + 状态指标 + 下方图片计算任务列表） -->
      <n-spin :show="isLoading && !models.length">
        <div class="space-y-4">
          <ModelCapabilityCard
            title="语义检索模型"
            subtitle="用于自然语言搜图、以图搜图与相似图查找"
            capability="VECTORS"
            :models="embeddingModels"
            :busy-ids="busyIds"
            @download="handleDownload"
            @enable="handleEnable"
            @disable="handleDisable"
            @delete="handleDelete"
          />

          <ModelCapabilityCard
            title="自动标签模型"
            subtitle="用于自动识别图像主体与属性并生成结构化标签"
            capability="TAGS"
            :models="taggerModels"
            :busy-ids="busyIds"
            @download="handleDownload"
            @enable="handleEnable"
            @disable="handleDisable"
            @delete="handleDelete"
          />
        </div>
      </n-spin>
    </main>
  </n-scrollbar>
</template>
