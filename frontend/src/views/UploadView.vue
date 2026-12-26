<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import {
  NButton,
  NCard,
  NEmpty,
  NIcon,
  NPagination,
  NProgress,
  NScrollbar,
  NSpace,
  NTag,
  NText,
  useMessage,
} from 'naive-ui'
import {
  ArrowSync24Regular,
  ArrowUpload24Regular,
  Delete24Regular,
  Dismiss24Regular,
  Folder24Regular,
  Image24Regular,
} from '@vicons/fluent'
import { useUploadStore, type UploadTaskStatus } from '../stores/upload'

const message = useMessage()
const uploadStore = useUploadStore()
// Android 13+ forces Photo Picker (which strips original filenames to 1000xxxxxx.jpg)
// whenever `accept="image/*"` is set; omitting `accept` on Android opens the file manager
// and preserves original filenames.
const isAndroid = typeof navigator !== 'undefined' && /Android/i.test(navigator.userAgent)

const fileInputRef = ref<HTMLInputElement | null>(null)
const folderInputRef = ref<HTMLInputElement | null>(null)
const dragOver = ref(false)
let dragDepth = 0

type FilterTab = 'ALL' | 'ACTIVE' | 'SUCCESS' | 'DUPLICATE' | 'FAILED'
const statusFilter = ref<FilterTab>('ALL')
const page = ref(1)
const PAGE_SIZE = 50

const statusFilterTabs = computed(() => [
  { value: 'ALL' as const, label: '全部', count: uploadStore.totalCount },
  { value: 'ACTIVE' as const, label: '进行中', count: uploadStore.activeTotalCount },
  { value: 'SUCCESS' as const, label: '成功', count: uploadStore.successCount },
  { value: 'DUPLICATE' as const, label: '重复', count: uploadStore.duplicateCount },
  { value: 'FAILED' as const, label: '失败', count: uploadStore.failedCount },
])

const filteredTasks = computed(() => {
  let list = uploadStore.tasks
  switch (statusFilter.value) {
    case 'ACTIVE':
      list = list.filter((t) => t.status === 'QUEUED' || t.status === 'UPLOADING')
      break
    case 'SUCCESS':
      list = list.filter((t) => t.status === 'SUCCESS')
      break
    case 'DUPLICATE':
      list = list.filter((t) => t.status === 'DUPLICATE')
      break
    case 'FAILED':
      list = list.filter((t) => t.status === 'FAILED')
      break
  }
  // Pin actively uploading items at the very top so real-time progress is always visible
  if (statusFilter.value === 'ALL' || statusFilter.value === 'ACTIVE') {
    return [...list].sort((a, b) => {
      const rank = (s: UploadTaskStatus) => (s === 'UPLOADING' ? 0 : s === 'QUEUED' ? 1 : 2)
      return rank(a.status) - rank(b.status)
    })
  }
  return list
})

watch([statusFilter, () => filteredTasks.value.length], () => {
  const maxPage = Math.max(1, Math.ceil(filteredTasks.value.length / PAGE_SIZE))
  if (page.value > maxPage) page.value = maxPage
})

const pagedTasks = computed(() => {
  const start = (page.value - 1) * PAGE_SIZE
  return filteredTasks.value.slice(start, start + PAGE_SIZE)
})

function formatBytes(bytes: number) {
  if (!bytes || bytes <= 0) return '0 B'
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / 1024 / 1024).toFixed(2)} MB`
}

function formatSpeed(bps: number) {
  if (!bps || bps <= 0) return ''
  if (bps < 1024 * 1024) return `${(bps / 1024).toFixed(0)} KB/s`
  return `${(bps / 1024 / 1024).toFixed(1)} MB/s`
}

function statusTagMeta(status: UploadTaskStatus): { label: string; type: 'default' | 'info' | 'success' | 'warning' | 'error' } {
  switch (status) {
    case 'UPLOADING':
      return { label: '上传中', type: 'info' }
    case 'QUEUED':
      return { label: '排队中', type: 'default' }
    case 'SUCCESS':
      return { label: '成功', type: 'success' }
    case 'DUPLICATE':
      return { label: '已去重', type: 'warning' }
    case 'FAILED':
      return { label: '失败', type: 'error' }
  }
}

function enqueue(files: File[]) {
  const count = uploadStore.enqueueFiles(files)
  if (count > 0) {
    message.info(`已添加 ${count} 张图片到上传队列`)
  } else {
    message.warning('未找到支持的图片文件')
  }
}

function handleFileSelect(e: Event) {
  const input = e.target as HTMLInputElement
  if (!input.files?.length) return
  enqueue(Array.from(input.files))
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
  if (files.length > 0) enqueue(files)
}

function onPaste(e: ClipboardEvent) {
  const tag = (e.target as HTMLElement)?.tagName
  if (tag === 'INPUT' || tag === 'TEXTAREA') return
  const files: File[] = []
  for (const item of e.clipboardData?.items ?? []) {
    if (item.type.startsWith('image/')) {
      const f = item.getAsFile()
      if (f) files.push(f)
    }
  }
  if (files.length > 0) enqueue(files)
}

onMounted(() => window.addEventListener('paste', onPaste))
onUnmounted(() => window.removeEventListener('paste', onPaste))

function handleRetryAllFailed() {
  const count = uploadStore.retryAllFailed()
  if (count > 0) message.info(`已重新加入 ${count} 个失败任务`)
}
</script>

<template>
  <n-scrollbar class="h-full">
    <main class="mx-auto w-full max-w-5xl min-w-0 space-y-4 p-3.5 sm:p-6 box-border">
      <div class="flex flex-wrap items-baseline justify-between gap-2">
        <div>
          <h1 class="text-lg font-semibold m-0">图片上传</h1>
          <n-text depth="3" class="text-xs mt-1 block">
            支持批量选择、导入文件夹、拖拽与 Ctrl+V 粘贴；上传自动去重并在后台持续运行，切换页面不会中断
          </n-text>
        </div>
      </div>

      <!-- 拖拽与按钮上传区 -->
      <n-card size="small">
        <div
          class="rounded-lg border-2 border-dashed p-6 sm:p-8 text-center transition-colors cursor-pointer"
          :class="
            dragOver
              ? 'border-emerald-500 bg-emerald-500/10'
              : 'border-gray-300 dark:border-neutral-700 bg-gray-50/70 dark:bg-neutral-900/50 hover:border-emerald-500/60'
          "
          @click="fileInputRef?.click()"
          @dragenter.prevent="onDragEnter"
          @dragover.prevent="onDragOver"
          @dragleave.prevent="onDragLeave"
          @drop.prevent="onDrop"
        >
          <n-icon size="38" class="text-emerald-600 dark:text-emerald-400 mb-2">
            <ArrowUpload24Regular />
          </n-icon>
          <div class="text-sm font-medium">
            {{ dragOver ? '松开鼠标，立即加入上传队列' : '拖拽图片到此处，或点击下方按钮选择文件' }}
          </div>
          <n-text depth="3" class="text-xs block mt-1 mb-4">
            支持批量导入大量图片（3 并发自动上传，重复文件按 SHA-256 自动跳过，入库后自动触发向量与标签计算）
          </n-text>
          <div class="flex flex-wrap items-center justify-center gap-2.5" @click.stop>
            <n-button type="primary" size="small" @click="fileInputRef?.click()">
              <template #icon><n-icon><Image24Regular /></n-icon></template>
              选择图片
            </n-button>
            <n-button secondary size="small" @click="folderInputRef?.click()">
              <template #icon><n-icon><Folder24Regular /></n-icon></template>
              导入文件夹
            </n-button>
          </div>
        </div>

        <input
          ref="fileInputRef"
          type="file"
          :accept="isAndroid ? undefined : 'image/*'"
          multiple
          class="hidden"
          @change="handleFileSelect"
        />
        <input ref="folderInputRef" type="file" webkitdirectory directory multiple class="hidden" @change="handleFileSelect" />
      </n-card>

      <!-- 总进度与统计面板 -->
      <n-card v-if="uploadStore.totalCount > 0" size="small">
        <div class="space-y-3">
          <div class="flex flex-wrap items-center justify-between gap-2">
            <div class="flex items-center gap-2">
              <span
                class="h-2.5 w-2.5 rounded-full shrink-0"
                :class="
                  uploadStore.isUploading
                    ? 'bg-emerald-500 animate-pulse'
                    : uploadStore.failedCount > 0
                      ? 'bg-amber-500'
                      : 'bg-emerald-500'
                "
              />
              <span class="text-sm font-semibold">{{ uploadStore.overallStage }}</span>
            </div>

            <n-space size="small">
              <n-button
                v-if="uploadStore.failedCount > 0"
                size="tiny"
                type="warning"
                secondary
                @click="handleRetryAllFailed"
              >
                <template #icon><n-icon><ArrowSync24Regular /></n-icon></template>
                重试全部失败 ({{ uploadStore.failedCount }})
              </n-button>
              <n-button
                v-if="uploadStore.finishedCount > 0"
                size="tiny"
                secondary
                @click="uploadStore.clearFinished()"
              >
                清除已完成
              </n-button>
              <n-button
                v-if="!uploadStore.isUploading"
                size="tiny"
                quaternary
                type="error"
                @click="uploadStore.clearAll()"
              >
                <template #icon><n-icon><Delete24Regular /></n-icon></template>
                清空列表
              </n-button>
            </n-space>
          </div>

          <div class="flex flex-wrap items-center gap-x-3 gap-y-1">
            <n-progress
              type="line"
              :percentage="uploadStore.overallPercent"
              :height="8"
              :show-indicator="false"
              :processing="uploadStore.isUploading"
              :status="uploadStore.failedCount > 0 && !uploadStore.isUploading ? 'warning' : 'success'"
              class="flex-1 min-w-[160px]"
            />
            <span class="shrink-0 whitespace-nowrap tabular-nums text-xs font-medium">
              {{ uploadStore.overallPercent.toFixed(1) }}% · {{ uploadStore.finishedCount }}/{{ uploadStore.totalCount }}
              <template v-if="uploadStore.isUploading && formatSpeed(uploadStore.currentSpeedBps)">
                · {{ formatSpeed(uploadStore.currentSpeedBps) }}
              </template>
            </span>
          </div>

          <div class="grid grid-cols-2 sm:grid-cols-5 gap-2 text-xs">
            <div class="col-span-2 sm:col-span-1 rounded bg-gray-50 dark:bg-neutral-900/70 border border-gray-200/80 dark:border-neutral-800 px-3 py-2">
              <div class="text-[11px] text-gray-500">总计</div>
              <div class="text-sm font-semibold tabular-nums mt-0.5">{{ uploadStore.totalCount }}</div>
            </div>
            <div class="rounded bg-gray-50 dark:bg-neutral-900/70 border border-gray-200/80 dark:border-neutral-800 px-3 py-2">
              <div class="text-[11px] text-gray-500">进行中 / 排队</div>
              <div class="text-sm font-semibold tabular-nums text-sky-600 dark:text-sky-400 mt-0.5">
                {{ uploadStore.activeTotalCount }}
              </div>
            </div>
            <div class="rounded bg-gray-50 dark:bg-neutral-900/70 border border-gray-200/80 dark:border-neutral-800 px-3 py-2">
              <div class="text-[11px] text-gray-500">成功入库</div>
              <div class="text-sm font-semibold tabular-nums text-emerald-600 dark:text-emerald-400 mt-0.5">
                {{ uploadStore.successCount }}
              </div>
            </div>
            <div class="rounded bg-gray-50 dark:bg-neutral-900/70 border border-gray-200/80 dark:border-neutral-800 px-3 py-2">
              <div class="text-[11px] text-gray-500">重复跳过</div>
              <div class="text-sm font-semibold tabular-nums text-amber-600 dark:text-amber-400 mt-0.5">
                {{ uploadStore.duplicateCount }}
              </div>
            </div>
            <div class="rounded bg-gray-50 dark:bg-neutral-900/70 border border-gray-200/80 dark:border-neutral-800 px-3 py-2">
              <div class="text-[11px] text-gray-500">失败</div>
              <div class="text-sm font-semibold tabular-nums text-red-500 mt-0.5">
                {{ uploadStore.failedCount }}
              </div>
            </div>
          </div>
        </div>
      </n-card>

      <!-- 上传任务明细列表 -->
      <n-card size="small">
        <template #header>
          <div class="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-2">
            <span class="text-sm font-semibold shrink-0">上传列表</span>
            <div class="flex flex-wrap items-center gap-1.5">
              <n-button
                v-for="tab in statusFilterTabs"
                :key="tab.value"
                size="tiny"
                :type="statusFilter === tab.value ? 'primary' : 'default'"
                :secondary="statusFilter === tab.value"
                :quaternary="statusFilter !== tab.value"
                @click="statusFilter = tab.value"
              >
                <span class="tabular-nums">{{ tab.label }} ({{ tab.count }})</span>
              </n-button>
            </div>
          </div>
        </template>

        <div v-if="pagedTasks.length === 0" class="py-10">
          <n-empty :description="uploadStore.totalCount === 0 ? '暂无上传记录，请从上方选择或拖入图片' : '当前筛选下无匹配记录'" />
        </div>

        <div v-else class="divide-y divide-gray-200 dark:divide-neutral-800">
          <div
            v-for="item in pagedTasks"
            :key="item.id"
            class="py-2.5 flex items-center justify-between gap-3 text-xs"
          >
            <div class="min-w-0 flex-1 space-y-1">
              <div class="flex items-center gap-2 min-w-0">
                <n-tag size="tiny" :bordered="false" :type="statusTagMeta(item.status).type" class="shrink-0">
                  {{ statusTagMeta(item.status).label }}
                </n-tag>
                <span class="font-medium truncate">{{ item.filename }}</span>
                <span class="text-gray-400 shrink-0 tabular-nums">
                  <template v-if="item.status === 'UPLOADING'">
                    {{ formatBytes(item.loadedBytes) }} / {{ formatBytes(item.size) }}
                  </template>
                  <template v-else>
                    {{ formatBytes(item.size) }}
                  </template>
                </span>
              </div>

              <div v-if="item.status === 'UPLOADING'" class="flex items-center gap-2">
                <n-progress
                  type="line"
                  :percentage="item.percent"
                  :height="4"
                  :show-indicator="false"
                  processing
                  class="flex-1"
                />
                <span class="text-[11px] text-sky-600 dark:text-sky-400 tabular-nums shrink-0 whitespace-nowrap">
                  {{ item.percent >= 100 ? '入库中' : `${item.percent}%` }}
                </span>
              </div>

              <div class="text-[11px] truncate" :class="item.status === 'FAILED' ? 'text-red-500' : 'text-gray-500'">
                {{ item.errorReason || item.stage }}
              </div>
            </div>

            <div class="flex items-center gap-1 shrink-0">
              <n-button
                v-if="item.status === 'FAILED'"
                size="tiny"
                type="warning"
                secondary
                @click="uploadStore.retryTask(item.id)"
              >
                重试
              </n-button>
              <n-button
                v-if="item.status !== 'UPLOADING'"
                size="tiny"
                quaternary
                circle
                aria-label="移除记录"
                @click="uploadStore.removeTask(item.id)"
              >
                <template #icon><n-icon><Dismiss24Regular /></n-icon></template>
              </n-button>
            </div>
          </div>
        </div>

        <div v-if="filteredTasks.length > PAGE_SIZE" class="flex justify-center pt-4">
          <n-pagination
            v-model:page="page"
            :item-count="filteredTasks.length"
            :page-size="PAGE_SIZE"
            size="small"
          />
        </div>
      </n-card>
    </main>
  </n-scrollbar>
</template>
