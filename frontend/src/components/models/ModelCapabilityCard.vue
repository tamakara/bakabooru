<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useMutation, useQuery, useQueryClient } from '@tanstack/vue-query'
import {
  NAlert,
  NButton,
  NCard,
  NEmpty,
  NIcon,
  NPopconfirm,
  NProgress,
  NSelect,
  NSpace,
  NTag,
  NText,
  NVirtualList,
  useMessage,
} from 'naive-ui'
import { ArrowSync24Regular, Delete24Regular, Pause24Regular, Play24Regular } from '@vicons/fluent'
import type { ModelCardDto } from '../../api/models'
import { analysisApi, type ModelJobItem } from '../../api/analysis'
import { extractErrorMessage } from '../../api/client'

const props = defineProps<{
  title: string
  subtitle: string
  capability: 'VECTORS' | 'TAGS'
  models: ModelCardDto[]
  busyIds: Set<string>
}>()

const emit = defineEmits<{
  (e: 'download', model: ModelCardDto): void
  (e: 'enable', model: ModelCardDto): void
  (e: 'disable', model: ModelCardDto): void
  (e: 'delete', model: ModelCardDto): void
}>()

const message = useMessage()
const queryClient = useQueryClient()

const selectedModelId = ref<string | null>(null)
const jobStatusFilter = ref<'ALL' | 'RUNNING' | 'PENDING' | 'FAILED' | 'COMPLETED'>('ALL')
const JOB_BATCH_SIZE = 100
const extraJobs = ref<ModelJobItem[]>([])
const nextBatchPage = ref(1)
const loadingMore = ref(false)
const exhausted = ref(false)

function resetExtraJobs() {
  extraJobs.value = []
  nextBatchPage.value = 1
  exhausted.value = false
}

watch([selectedModelId, jobStatusFilter], () => {
  resetExtraJobs()
})

const jobFilterTabs = computed(() => [
  { value: 'ALL' as const, label: '全部', count: totalJobCount.value },
  { value: 'RUNNING' as const, label: '计算中', count: jobData.value?.runningCount ?? 0 },
  { value: 'PENDING' as const, label: '排队', count: jobData.value?.pendingCount ?? 0 },
  { value: 'FAILED' as const, label: '失败', count: jobData.value?.failedCount ?? 0 },
  { value: 'COMPLETED' as const, label: '完成', count: jobData.value?.succeededCount ?? 0 },
])

// Auto-select active model (or first model) on load / when models change
watch(
  () => props.models,
  (list) => {
    if (!list.length) {
      selectedModelId.value = null
      return
    }
    if (!selectedModelId.value || !list.some((m) => m.id === selectedModelId.value)) {
      const active = list.find((m) => m.active)
      selectedModelId.value = (active ?? list[0])!.id
    }
  },
  { immediate: true }
)

const selectedModel = computed(() =>
  props.models.find((m) => m.id === selectedModelId.value) ?? props.models[0] ?? null
)

const modelSelectOptions = computed(() =>
  props.models.map((m) => ({
    label: m.active ? `${m.name}（当前启用）` : m.name,
    value: m.id,
  }))
)

const hasOtherActivating = computed(() =>
  selectedModel.value
    ? props.models.some((item) => item.activating && item.id !== selectedModel.value!.id)
    : false
)

const missingCount = computed(() => {
  const m = selectedModel.value
  if (!m) return 0
  return Math.max(0, m.totalImageCount - m.indexedImageCount)
})

const { data: jobData } = useQuery({
  queryKey: ['model-jobs', selectedModelId, jobStatusFilter],
  queryFn: () => analysisApi.listJobs(selectedModelId.value!, jobStatusFilter.value, 0, JOB_BATCH_SIZE),
  enabled: computed(() => Boolean(selectedModelId.value)),
  refetchInterval: (query) => {
    const d = query.state.data
    if (d?.paused && (d?.runningCount ?? 0) === 0) return 5000
    const active = (d?.runningCount ?? 0) + (d?.pendingCount ?? 0)
    return active > 0 || selectedModel.value?.computing ? 1500 : 5000
  },
  retry: 1,
})

const isPaused = computed(() => Boolean(jobData.value?.paused))

const visibleJobs = computed<ModelJobItem[]>(() => {
  const head = jobData.value?.jobs ?? []
  if (!extraJobs.value.length) return head
  const seen = new Set(head.map((item) => item.id))
  const merged = [...head]
  for (const item of extraJobs.value) {
    if (!seen.has(item.id)) {
      seen.add(item.id)
      merged.push(item)
    }
  }
  return merged
})

const hasMoreJobs = computed(() => {
  if (exhausted.value) return false
  const total = jobData.value?.totalElements ?? 0
  return visibleJobs.value.length < total
})

async function loadMoreJobs() {
  if (loadingMore.value || !hasMoreJobs.value || !selectedModelId.value) return
  const targetModel = selectedModelId.value
  const targetFilter = jobStatusFilter.value
  const targetPage = nextBatchPage.value
  loadingMore.value = true
  try {
    const res = await analysisApi.listJobs(targetModel, targetFilter, targetPage, JOB_BATCH_SIZE)
    if (selectedModelId.value !== targetModel || jobStatusFilter.value !== targetFilter) {
      return
    }
    if (!res.jobs.length) {
      exhausted.value = true
      return
    }
    extraJobs.value = [...extraJobs.value, ...res.jobs]
    nextBatchPage.value = targetPage + 1
    if (res.jobs.length < JOB_BATCH_SIZE) {
      exhausted.value = true
    }
  } finally {
    loadingMore.value = false
  }
}

function handleVirtualScroll(e: Event) {
  const el = e.target as HTMLElement | null
  if (!el || loadingMore.value || !hasMoreJobs.value) return
  if (el.scrollHeight - el.scrollTop - el.clientHeight < 180) {
    void loadMoreJobs()
  }
}

const totalJobCount = computed(() => {
  const d = jobData.value
  if (!d) return 0
  return d.runningCount + d.pendingCount + d.succeededCount + d.failedCount
})

const activeJobCount = computed(() => {
  const d = jobData.value
  if (!d) return 0
  return d.runningCount + d.pendingCount
})

const overallJobPercent = computed(() => {
  const d = jobData.value
  if (d && totalJobCount.value > 0) {
    return Math.min(100, Number((((d.succeededCount + d.failedCount) / totalJobCount.value) * 100).toFixed(1)))
  }
  const m = selectedModel.value
  if (m && m.totalImageCount > 0) {
    return Math.min(100, Number(((m.indexedImageCount / m.totalImageCount) * 100).toFixed(1)))
  }
  return 0
})

const backfillMutation = useMutation({
  mutationFn: () => {
    const id = selectedModel.value?.id
    return props.capability === 'VECTORS'
      ? analysisApi.backfillVectors(id)
      : analysisApi.backfillTags(id)
  },
  onSuccess: async (res) => {
    await queryClient.invalidateQueries({ queryKey: ['models-overview'] })
    await queryClient.invalidateQueries({ queryKey: ['model-jobs'] })
    message.success(
      props.capability === 'VECTORS'
        ? `已为 ${res.enqueued} 张图片加入向量计算队列`
        : `已为 ${res.enqueued} 张图片加入自动标签队列`
    )
  },
  onError: (err) => message.error(extractErrorMessage(err, '提交补全任务失败')),
})

const retryFailedMutation = useMutation({
  mutationFn: () => analysisApi.retryFailed(selectedModel.value?.id),
  onSuccess: async (res) => {
    await queryClient.invalidateQueries({ queryKey: ['models-overview'] })
    await queryClient.invalidateQueries({ queryKey: ['model-jobs'] })
    message.success(`已重新入队 ${res.retried} 个失败任务`)
  },
  onError: (err) => message.error(extractErrorMessage(err, '重试失败任务异常')),
})

const clearJobsMutation = useMutation({
  mutationFn: () => analysisApi.clearJobs(selectedModel.value!.id),
  onSuccess: async (res) => {
    resetExtraJobs()
    await queryClient.invalidateQueries({ queryKey: ['models-overview'] })
    await queryClient.invalidateQueries({ queryKey: ['model-jobs'] })
    message.success(`已清空 ${res.cleared} 条任务记录`)
  },
  onError: (err) => message.error(extractErrorMessage(err, '清空任务列表异常')),
})

const togglePauseMutation = useMutation({
  mutationFn: () =>
    isPaused.value
      ? analysisApi.resumeModel(selectedModel.value!.id)
      : analysisApi.pauseModel(selectedModel.value!.id),
  onSuccess: async (res) => {
    await queryClient.invalidateQueries({ queryKey: ['models-overview'] })
    await queryClient.invalidateQueries({ queryKey: ['model-jobs'] })
    message.info(res.paused ? '已暂停该模型的后台计算队列' : '已恢复该模型的后台计算队列')
  },
  onError: (err) => message.error(extractErrorMessage(err, '切换暂停状态失败')),
})

const retryingJobId = ref<number | null>(null)
async function handleRetrySingleJob(job: ModelJobItem) {
  retryingJobId.value = job.id
  try {
    await analysisApi.retryJob(job.id)
    await queryClient.invalidateQueries({ queryKey: ['models-overview'] })
    await queryClient.invalidateQueries({ queryKey: ['model-jobs'] })
    message.info(`已重新入队「${job.imageTitle}」`)
  } catch (err) {
    message.error(extractErrorMessage(err, '重试任务失败'))
  } finally {
    retryingJobId.value = null
  }
}

function formatBytes(bytes: number) {
  if (!bytes || bytes <= 0) return '0 B'
  const gb = bytes / 1024 / 1024 / 1024
  if (gb >= 1) return `${gb.toFixed(2)} GB`
  const mb = bytes / 1024 / 1024
  if (mb >= 1) return `${mb.toFixed(1)} MB`
  return `${(bytes / 1024).toFixed(0)} KB`
}

function formatTime(iso: string) {
  if (!iso) return ''
  const d = new Date(iso)
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

function jobStatusTag(status: ModelJobItem['status']): { label: string; type: 'default' | 'info' | 'success' | 'error' } {
  switch (status) {
    case 'RUNNING':
      return { label: '计算中', type: 'info' }
    case 'PENDING':
      return { label: '排队中', type: 'default' }
    case 'COMPLETED':
      return { label: '已完成', type: 'success' }
    case 'FAILED':
      return { label: '失败', type: 'error' }
  }
}
</script>

<template>
  <n-card size="small">
    <template #header>
      <div class="flex flex-wrap items-center justify-between gap-3">
        <div class="min-w-0">
          <div class="text-sm font-semibold">{{ title }}</div>
          <n-text depth="3" class="text-xs font-normal block mt-0.5">{{ subtitle }}</n-text>
        </div>

        <!-- 模型下拉切换（后续支持多模型扩展，不占满列表） -->
        <div v-if="models.length" class="w-full sm:w-64 shrink-0">
          <n-select
            v-model:value="selectedModelId"
            :options="modelSelectOptions"
            size="small"
            placeholder="选择模型"
          />
        </div>
      </div>
    </template>

    <div v-if="!selectedModel" class="py-6">
      <n-empty description="暂无可用模型" />
    </div>

    <div v-else class="space-y-4">
      <!-- ① 当前所选模型信息与启停控制 -->
      <div class="space-y-3">
        <div class="flex flex-col sm:flex-row sm:items-start sm:justify-between gap-3">
          <div class="min-w-0 flex-1 space-y-1">
            <div class="flex flex-wrap items-center gap-2">
              <span class="font-medium text-sm">{{ selectedModel.name }}</span>

              <n-tag v-if="selectedModel.active" size="tiny" type="success">当前启用</n-tag>
              <n-tag v-if="selectedModel.activating" size="tiny" type="info">启动中...</n-tag>
              <n-tag v-else-if="selectedModel.computing" size="tiny" type="info">计算中</n-tag>
              <n-tag v-else-if="selectedModel.active && selectedModel.loadState === 'LOADED'" size="tiny" :bordered="false" type="success">
                已就绪
              </n-tag>
              <n-tag v-else-if="selectedModel.loadState === 'FAILED'" size="tiny" type="error">启动失败</n-tag>
              <n-tag v-else-if="!selectedModel.active && selectedModel.state === 'READY'" size="tiny" :bordered="false">已下载</n-tag>
              <n-tag v-else-if="selectedModel.state === 'DOWNLOADING'" size="tiny" type="info">下载中</n-tag>
              <n-tag v-else-if="selectedModel.state === 'FAILED'" size="tiny" type="error">下载失败</n-tag>
              <n-tag v-else-if="!selectedModel.active" size="tiny" :bordered="false">未下载</n-tag>
            </div>

            <n-text depth="3" class="text-xs block">{{ selectedModel.description }}</n-text>

            <div class="flex flex-wrap items-center gap-2 pt-0.5 text-xs text-gray-500">
              <span>{{ selectedModel.languages.join(' / ') }}</span>
              <template v-if="selectedModel.dimension">
                <span>·</span>
                <span>{{ selectedModel.dimension }} 维</span>
              </template>
              <span>·</span>
              <a
                :href="selectedModel.huggingFaceUrl"
                target="_blank"
                rel="noopener noreferrer"
                class="text-blue-600 dark:text-blue-400 hover:underline"
              >
                Hugging Face
              </a>
            </div>
          </div>

          <n-space size="small" align="center" class="shrink-0">
            <n-button
              v-if="selectedModel.active && missingCount > 0"
              size="small"
              type="info"
              secondary
              :loading="backfillMutation.isPending.value"
              @click="backfillMutation.mutate()"
            >
              补全缺失 ({{ missingCount }})
            </n-button>

            <n-button
              v-if="selectedModel.state === 'NOT_INSTALLED' || selectedModel.state === 'FAILED'"
              size="small"
              type="primary"
              secondary
              class="w-[88px]"
              :loading="busyIds.has(selectedModel.id)"
              @click="emit('download', selectedModel)"
            >
              {{ selectedModel.state === 'FAILED' ? '重试下载' : '下载' }}
            </n-button>

            <n-button
              v-else-if="selectedModel.activating"
              size="small"
              type="primary"
              class="w-[88px]"
              loading
              disabled
            >
              启动中
            </n-button>

            <n-button
              v-else-if="selectedModel.state === 'READY' && (!selectedModel.active || selectedModel.loadState === 'FAILED')"
              size="small"
              type="primary"
              class="w-[88px]"
              :loading="busyIds.has(selectedModel.id)"
              :disabled="hasOtherActivating"
              @click="emit('enable', selectedModel)"
            >
              {{ selectedModel.loadState === 'FAILED' ? '重试启动' : '启用' }}
            </n-button>

            <n-button
              v-else-if="selectedModel.active"
              size="small"
              secondary
              class="w-[88px]"
              :loading="busyIds.has(selectedModel.id)"
              :disabled="hasOtherActivating"
              @click="emit('disable', selectedModel)"
            >
              停用
            </n-button>

            <n-popconfirm
              v-if="selectedModel.state === 'READY'"
              :disabled="selectedModel.activating || busyIds.has(selectedModel.id)"
              @positive-click="emit('delete', selectedModel)"
            >
              <template #trigger>
                <n-button
                  size="small"
                  quaternary
                  type="error"
                  :disabled="selectedModel.activating || busyIds.has(selectedModel.id)"
                >
                  删除缓存
                </n-button>
              </template>
              仅删除本地模型权重文件，保留已生成的向量和标签。
            </n-popconfirm>
          </n-space>
        </div>

        <!-- 模型状态与资源指标条 -->
        <div class="grid grid-cols-2 sm:grid-cols-4 gap-2.5 rounded-md bg-gray-50 dark:bg-neutral-900/70 border border-gray-200/80 dark:border-neutral-800 px-3 py-2 text-xs">
          <div class="space-y-0.5">
            <n-text depth="3" class="text-[11px] block">运行状态</n-text>
            <div class="flex items-center gap-1.5 font-medium">
              <span
                class="h-2 w-2 rounded-full shrink-0"
                :class="
                  selectedModel.computing
                    ? 'bg-emerald-500 animate-pulse'
                    : selectedModel.loaded
                      ? 'bg-emerald-500'
                      : 'bg-gray-400'
                "
              />
              <span>
                {{
                  selectedModel.computing
                    ? `计算中${selectedModel.activeRequests > 0 ? ` (${selectedModel.activeRequests})` : ''}`
                    : selectedModel.loaded
                      ? '空闲待命'
                      : '未加载'
                }}
              </span>
            </div>
          </div>

          <div class="space-y-0.5">
            <n-text depth="3" class="text-[11px] block">分析队列</n-text>
            <div class="font-medium tabular-nums">
              <span>运行 {{ selectedModel.runningJobs }} · 排队 {{ selectedModel.pendingJobs }}</span>
              <span v-if="selectedModel.failedJobs > 0" class="text-red-500 ml-1">· 失败 {{ selectedModel.failedJobs }}</span>
            </div>
          </div>

          <div class="space-y-0.5">
            <n-text depth="3" class="text-[11px] block">显存 / 内存</n-text>
            <div class="font-medium tabular-nums">
              <template v-if="selectedModel.loaded">
                {{ selectedModel.runtimeMemoryBytes > 0 ? formatBytes(selectedModel.runtimeMemoryBytes) : selectedModel.vramHint }}
              </template>
              <template v-else>
                未占用（约 {{ selectedModel.vramHint }}）
              </template>
            </div>
          </div>

          <div class="space-y-0.5">
            <n-text depth="3" class="text-[11px] block">模型文件 · 图库覆盖</n-text>
            <div class="font-medium tabular-nums">
              <span>{{ selectedModel.diskBytes > 0 ? formatBytes(selectedModel.diskBytes) : '未下载' }}</span>
              <template v-if="selectedModel.totalImageCount > 0">
                <span class="text-gray-400 mx-1">·</span>
                <span>{{ selectedModel.indexedImageCount }}/{{ selectedModel.totalImageCount }}</span>
              </template>
            </div>
          </div>
        </div>

        <!-- 实时下载进度 -->
        <div v-if="selectedModel.state === 'DOWNLOADING'" class="space-y-1.5">
          <div class="flex items-center gap-2.5">
            <n-progress
              type="line"
              :percentage="selectedModel.downloadProgress"
              :height="6"
              :show-indicator="false"
              class="flex-1"
            />
            <span class="shrink-0 whitespace-nowrap tabular-nums text-xs text-gray-500">
              {{ selectedModel.downloadProgress.toFixed(1) }}%
            </span>
          </div>
          <div class="flex items-center justify-between gap-2 text-xs text-gray-500">
            <span class="truncate">{{ selectedModel.currentFile || '正在获取文件列表...' }}</span>
            <span v-if="selectedModel.totalBytes > 0" class="shrink-0 whitespace-nowrap tabular-nums">
              {{ formatBytes(selectedModel.downloadedBytes) }} / {{ formatBytes(selectedModel.totalBytes) }}
            </span>
          </div>
        </div>

        <!-- 模型错误提示 -->
        <n-alert
          v-if="!selectedModel.activating && (selectedModel.errorMessage || selectedModel.loadError)"
          type="error"
          :bordered="false"
          class="text-xs"
        >
          {{ selectedModel.loadError || selectedModel.errorMessage }}
        </n-alert>
      </div>

      <!-- ② 下方：该模型的计算任务列表与整体进度 -->
      <div class="border-t border-gray-200 dark:border-neutral-800 pt-3.5 space-y-3">
        <div class="flex flex-wrap items-center justify-between gap-2">
          <div class="flex items-center gap-2">
            <span class="text-xs font-semibold">计算任务进度</span>
            <n-tag v-if="isPaused" size="tiny" :bordered="false" type="warning">
              {{ activeJobCount > 0 ? `已暂停 · 剩余 ${activeJobCount}` : '已暂停' }}
            </n-tag>
            <n-tag v-else size="tiny" :bordered="false" :type="activeJobCount > 0 ? 'info' : 'default'">
              {{ activeJobCount > 0 ? `处理中 · 剩余 ${activeJobCount}` : '队列空闲' }}
            </n-tag>
          </div>

          <div class="flex flex-wrap items-center gap-1.5">
            <n-button
              size="tiny"
              :type="isPaused ? 'primary' : 'warning'"
              :secondary="!isPaused"
              :loading="togglePauseMutation.isPending.value"
              @click="togglePauseMutation.mutate()"
            >
              <template #icon>
                <n-icon>
                  <Play24Regular v-if="isPaused" />
                  <Pause24Regular v-else />
                </n-icon>
              </template>
              {{ isPaused ? '恢复计算' : '暂停计算' }}
            </n-button>

            <n-button
              size="tiny"
              type="warning"
              secondary
              :disabled="(jobData?.failedCount ?? 0) === 0"
              :loading="retryFailedMutation.isPending.value"
              @click="retryFailedMutation.mutate()"
            >
              <template #icon><n-icon><ArrowSync24Regular /></n-icon></template>
              失败重试{{ (jobData?.failedCount ?? 0) > 0 ? ` (${jobData?.failedCount})` : '' }}
            </n-button>

            <n-popconfirm
              :disabled="totalJobCount === 0 || clearJobsMutation.isPending.value"
              @positive-click="clearJobsMutation.mutate()"
            >
              <template #trigger>
                <n-button
                  size="tiny"
                  quaternary
                  type="error"
                  :disabled="totalJobCount === 0"
                  :loading="clearJobsMutation.isPending.value"
                >
                  <template #icon><n-icon><Delete24Regular /></n-icon></template>
                  清空列表
                </n-button>
              </template>
              将清空该模型下全部排队中、已完成与失败的任务记录（正在计算中的当前图片将在完成后停止）。
            </n-popconfirm>
          </div>
        </div>

        <!-- 整体计算进度条 -->
        <div class="space-y-1.5">
          <div class="flex items-center gap-3">
            <n-progress
              type="line"
              :percentage="overallJobPercent"
              :height="6"
              :show-indicator="false"
              :status="(jobData?.failedCount ?? 0) > 0 && activeJobCount === 0 ? 'warning' : 'success'"
              class="flex-1"
            />
            <span class="shrink-0 whitespace-nowrap tabular-nums text-xs text-gray-500">
              {{ overallJobPercent.toFixed(1) }}%
              <template v-if="totalJobCount > 0">
                · {{ (jobData?.succeededCount ?? 0) + (jobData?.failedCount ?? 0) }}/{{ totalJobCount }}
              </template>
            </span>
          </div>

          <div class="flex flex-wrap items-center gap-1.5">
            <n-button
              v-for="tab in jobFilterTabs"
              :key="tab.value"
              size="tiny"
              :type="jobStatusFilter === tab.value ? 'primary' : 'default'"
              :secondary="jobStatusFilter === tab.value"
              :quaternary="jobStatusFilter !== tab.value"
              @click="jobStatusFilter = tab.value"
            >
              <span class="tabular-nums">{{ tab.label }} ({{ tab.count }})</span>
            </n-button>
          </div>
        </div>

        <!-- 任务明细虚拟滚动列表 -->
        <div
          v-if="visibleJobs.length"
          class="rounded-md border border-gray-200 dark:border-neutral-800 overflow-hidden"
        >
          <n-virtual-list
            style="max-height: 288px"
            :item-size="48"
            item-resizable
            :items="visibleJobs"
            key-field="id"
            @scroll="handleVirtualScroll"
          >
            <template #default="{ item: job }">
              <div
                class="px-3 py-2 flex items-center justify-between gap-3 text-xs border-b border-gray-200/80 dark:border-neutral-800 last:border-b-0"
              >
                <div class="flex items-center gap-2.5 min-w-0 flex-1">
                  <img
                    :src="job.thumbnailUrl"
                    :alt="job.imageTitle"
                    class="h-7 w-7 rounded-sm object-cover shrink-0 bg-gray-200 dark:bg-neutral-800"
                    loading="lazy"
                  />
                  <div class="min-w-0 flex-1">
                    <div class="flex items-center gap-1.5 min-w-0">
                      <n-tag size="tiny" :bordered="false" :type="jobStatusTag(job.status).type" class="shrink-0">
                        {{ jobStatusTag(job.status).label }}
                      </n-tag>
                      <span class="font-medium truncate">{{ job.imageTitle }}</span>
                      <span v-if="job.attempts > 1" class="text-[11px] text-gray-400 shrink-0 tabular-nums">
                        第 {{ job.attempts }} 次
                      </span>
                    </div>
                    <div v-if="job.errorMessage" class="text-[11px] text-red-500 truncate mt-0.5">
                      {{ job.errorMessage }}
                    </div>
                  </div>
                </div>

                <div class="flex items-center gap-2 shrink-0">
                  <span class="text-[11px] text-gray-400 tabular-nums hidden sm:inline">
                    {{ formatTime(job.updatedAt) }}
                  </span>
                  <n-button
                    v-if="job.status === 'FAILED'"
                    size="tiny"
                    type="warning"
                    secondary
                    :loading="retryingJobId === job.id"
                    @click="handleRetrySingleJob(job)"
                  >
                    重试
                  </n-button>
                </div>
              </div>
            </template>
          </n-virtual-list>

          <div
            v-if="loadingMore || hasMoreJobs"
            class="px-3 py-1.5 text-center text-[11px] text-gray-400 dark:text-neutral-500 border-t border-gray-200/80 dark:border-neutral-800 tabular-nums"
          >
            {{
              loadingMore
                ? '正在加载更多...'
                : `已加载 ${visibleJobs.length.toLocaleString()} / ${(jobData?.totalElements ?? 0).toLocaleString()} 条，向下滚动继续加载`
            }}
          </div>
        </div>

        <div v-else class="py-5 text-center text-xs text-gray-400 dark:text-neutral-500 rounded-md border border-dashed border-gray-200 dark:border-neutral-800">
          {{ totalJobCount === 0 ? '暂无计算任务记录' : '当前筛选状态下无任务' }}
        </div>
      </div>
    </div>
  </n-card>
</template>
