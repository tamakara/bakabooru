<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useMutation, useQuery, useQueryClient } from '@tanstack/vue-query'
import { NButton, NCard, NIcon, NProgress, NTag, useMessage } from 'naive-ui'
import {
  ArrowSync24Regular,
  ArrowUpload24Regular,
  ChevronDown24Regular,
  ChevronUp24Regular,
  Dismiss24Regular,
  Folder24Regular,
  Image24Regular,
} from '@vicons/fluent'
import { analysisApi } from '../../api/analysis'
import { useUploadStore } from '../../stores/upload'

const message = useMessage()
const queryClient = useQueryClient()
const uploadStore = useUploadStore()

const expanded = ref(false)
const dragOver = ref(false)
let dragDepth = 0

const fileInputRef = ref<HTMLInputElement | null>(null)
const folderInputRef = ref<HTMLInputElement | null>(null)

const { data: summary } = useQuery({
  queryKey: ['analysis-summary'],
  queryFn: analysisApi.summary,
  refetchInterval: (query) => {
    const val = query.state.data
    const active = (val?.pendingCount ?? 0) + (val?.runningCount ?? 0)
    return active > 0 || uploadStore.isUploading ? 1500 : 6000
  },
  retry: 1,
})

const aiActive = computed(() => (summary.value?.pendingCount ?? 0) + (summary.value?.runningCount ?? 0))
const aiFailed = computed(() => summary.value?.failedCount ?? 0)

watch(aiActive, (now, prev) => {
  if (prev > 0 && now === 0) {
    queryClient.invalidateQueries({ queryKey: ['gallery'] })
    queryClient.invalidateQueries({ queryKey: ['models'] })
  }
})

const uploadPercent = computed(() => {
  if (uploadStore.totalEnqueued <= 0) return 100
  const done = uploadStore.completedCount + uploadStore.duplicateCount + uploadStore.errors.length
  return Math.min(100, Math.round((done / uploadStore.totalEnqueued) * 100))
})

const retryAllMutation = useMutation({
  mutationFn: analysisApi.retryFailed,
  onSuccess: async (res) => {
    await queryClient.invalidateQueries({ queryKey: ['analysis-summary'] })
    message.success(`已重新加入 ${res.retried} 个失败任务`)
  },
})

const clearFailedMutation = useMutation({
  mutationFn: analysisApi.clearFailed,
  onSuccess: async () => {
    await queryClient.invalidateQueries({ queryKey: ['analysis-summary'] })
    message.success('已清空失败记录')
  },
})

function enqueueSelected(files: File[]) {
  const count = uploadStore.enqueueFiles(files)
  if (count > 0) {
    expanded.value = true
    message.info(`已加入 ${count} 张图片到上传队列`)
  } else {
    message.warning('未找到支持的图片文件')
  }
}

function handleFileSelect(e: Event) {
  const input = e.target as HTMLInputElement
  if (!input.files?.length) return
  enqueueSelected(Array.from(input.files))
  input.value = ''
}

function onDragEnter(e: DragEvent) {
  if (!e.dataTransfer?.types.includes('Files')) return
  dragDepth++
  dragOver.value = true
}

function onDragOver(e: DragEvent) {
  if (e.dataTransfer?.types.includes('Files')) {
    e.dataTransfer.dropEffect = 'copy'
  }
}

function onDragLeave() {
  dragDepth = Math.max(0, dragDepth - 1)
  if (dragDepth === 0) dragOver.value = false
}

function onDrop(e: DragEvent) {
  dragDepth = 0
  dragOver.value = false
  const files = Array.from(e.dataTransfer?.files ?? [])
  if (files.length > 0) {
    enqueueSelected(files)
  }
}
</script>

<template>
  <div
    class="fixed bottom-12 right-3 sm:right-4 z-40 transition-all duration-200"
    :class="expanded ? 'w-80 sm:w-[340px] max-w-[calc(100vw-1.5rem)]' : 'w-auto max-w-[calc(100vw-1.5rem)]'"
    @dragenter.prevent="onDragEnter"
    @dragover.prevent="onDragOver"
    @dragleave.prevent="onDragLeave"
    @drop.prevent="onDrop"
  >
    <n-card
      size="small"
      class="shadow-lg transition-all"
      :class="dragOver ? '!border-emerald-500 ring-2 ring-emerald-500/35' : ''"
      content-style="padding: 10px 12px;"
    >
      <!-- 顶部栏（收起态即为常驻悬浮小栏，支持直接拖入文件上传） -->
      <div class="flex cursor-pointer items-center justify-between gap-2.5 select-none" @click="expanded = !expanded">
        <div class="flex items-center gap-2 text-xs font-medium min-w-0">
          <template v-if="dragOver">
            <n-icon size="16" class="text-emerald-500 shrink-0"><ArrowUpload24Regular /></n-icon>
            <span class="truncate text-emerald-600 dark:text-emerald-400">松开即可上传图片</span>
          </template>
          <template v-else-if="uploadStore.isUploading">
            <span class="h-2 w-2 shrink-0 animate-pulse rounded-full bg-emerald-500" />
            <span class="truncate tabular-nums">
              上传中 ({{ uploadStore.completedCount + uploadStore.duplicateCount }}/{{ uploadStore.totalEnqueued }})
            </span>
          </template>
          <template v-else-if="aiActive > 0">
            <span class="h-2 w-2 shrink-0 animate-pulse rounded-full bg-emerald-500" />
            <span class="truncate tabular-nums">后台分析中 · 剩 {{ aiActive }}</span>
          </template>
          <template v-else-if="aiFailed > 0 || uploadStore.errors.length > 0">
            <span class="h-2 w-2 shrink-0 rounded-full bg-amber-500" />
            <span class="truncate tabular-nums">任务异常 ({{ aiFailed + uploadStore.errors.length }})</span>
          </template>
          <template v-else-if="uploadStore.hasActivity">
            <span class="h-2 w-2 shrink-0 rounded-full bg-emerald-500" />
            <span class="truncate tabular-nums">
              上传完成 (+{{ uploadStore.completedCount }}{{ uploadStore.duplicateCount ? ` · 重复 ${uploadStore.duplicateCount}` : '' }})
            </span>
          </template>
          <template v-else>
            <n-icon size="16" class="text-emerald-600 dark:text-emerald-400 shrink-0">
              <ArrowUpload24Regular />
            </n-icon>
            <span class="whitespace-nowrap">上传列表</span>
          </template>
        </div>

        <div class="flex items-center gap-1 shrink-0">
          <n-button
            v-if="!expanded"
            size="tiny"
            secondary
            type="primary"
            @click.stop="fileInputRef?.click()"
          >
            上传
          </n-button>
          <n-button text size="tiny" :aria-label="expanded ? '收起上传列表' : '展开上传列表'" @click.stop="expanded = !expanded">
            <template #icon>
              <n-icon>
                <ChevronDown24Regular v-if="expanded" />
                <ChevronUp24Regular v-else />
              </n-icon>
            </template>
          </n-button>
        </div>
      </div>

      <!-- 上传进度条 -->
      <div v-if="uploadStore.isUploading" class="mt-2">
        <n-progress type="line" :percentage="uploadPercent" :show-indicator="false" :height="4" />
      </div>

      <!-- 展开后的上传面板 -->
      <div v-if="expanded" class="mt-3 space-y-3 border-t border-gray-200 dark:border-neutral-800 pt-3 text-xs">
        <!-- 拖拽上传区域 + 按钮 -->
        <div
          class="rounded-lg border border-dashed p-3 text-center transition-colors"
          :class="
            dragOver
              ? 'border-emerald-500 bg-emerald-500/10'
              : 'border-gray-300 dark:border-neutral-700 bg-gray-50/70 dark:bg-neutral-900/60'
          "
        >
          <div class="text-xs text-gray-500 dark:text-neutral-400 mb-2">
            {{ dragOver ? '松开鼠标，立即加入上传队列' : '拖拽图片到此小栏上传，或点击下方按钮' }}
          </div>
          <div class="flex items-center justify-center gap-2">
            <n-button size="tiny" type="primary" secondary @click="fileInputRef?.click()">
              <template #icon><n-icon><Image24Regular /></n-icon></template>
              选择图片
            </n-button>
            <n-button size="tiny" secondary @click="folderInputRef?.click()">
              <template #icon><n-icon><Folder24Regular /></n-icon></template>
              导入文件夹
            </n-button>
          </div>
        </div>

        <!-- 本次上传记录 -->
        <div v-if="uploadStore.hasActivity" class="space-y-1.5 max-h-36 overflow-y-auto">
          <div class="flex items-center justify-between text-gray-500 dark:text-neutral-400">
            <span>本次上传</span>
            <div class="flex items-center gap-2">
              <span class="tabular-nums">新增 {{ uploadStore.completedCount }} · 重复 {{ uploadStore.duplicateCount }}</span>
              <n-button
                v-if="!uploadStore.isUploading"
                text
                size="tiny"
                aria-label="清空本次上传记录"
                @click="uploadStore.clearSummary()"
              >
                <template #icon><n-icon><Dismiss24Regular /></n-icon></template>
              </n-button>
            </div>
          </div>

          <div
            v-for="err in uploadStore.errors.slice(0, 6)"
            :key="err.id"
            class="rounded bg-red-500/10 px-2 py-1 text-red-500"
          >
            <div class="truncate font-medium">{{ err.filename }}</div>
            <div class="truncate opacity-80">{{ err.reason }}</div>
          </div>
        </div>

        <!-- 后台分析队列 -->
        <div class="space-y-2 border-t border-gray-200 dark:border-neutral-800 pt-2.5">
          <div class="flex items-center justify-between text-gray-500 dark:text-neutral-400">
            <span>后台分析队列</span>
            <div class="flex gap-1.5">
              <n-tag size="tiny" :bordered="false" :type="aiActive > 0 ? 'info' : 'default'">队列 {{ aiActive }}</n-tag>
              <n-tag v-if="aiFailed > 0" size="tiny" :bordered="false" type="error">失败 {{ aiFailed }}</n-tag>
            </div>
          </div>

          <div v-if="summary?.failedJobs?.length" class="space-y-1.5 max-h-36 overflow-y-auto">
            <div
              v-for="job in summary.failedJobs.slice(0, 6)"
              :key="job.id"
              class="rounded border border-gray-200 dark:border-neutral-800 px-2 py-1"
            >
              <div class="flex justify-between gap-2">
                <span class="truncate font-medium">{{ job.imageTitle }}</span>
                <span class="shrink-0 text-gray-500">{{ job.capability }}</span>
              </div>
              <div class="truncate text-red-500">{{ job.errorMessage || '推理失败' }}</div>
            </div>

            <div class="flex justify-end gap-2 pt-1">
              <n-button size="tiny" secondary :loading="clearFailedMutation.isPending.value" @click="clearFailedMutation.mutate()">
                清空失败
              </n-button>
              <n-button size="tiny" type="primary" secondary :loading="retryAllMutation.isPending.value" @click="retryAllMutation.mutate()">
                <template #icon><n-icon><ArrowSync24Regular /></n-icon></template>
                重试全部
              </n-button>
            </div>
          </div>
        </div>
      </div>

      <input ref="fileInputRef" type="file" accept="image/*" multiple class="hidden" @change="handleFileSelect" />
      <input ref="folderInputRef" type="file" webkitdirectory directory multiple class="hidden" @change="handleFileSelect" />
    </n-card>
  </div>
</template>
