<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, shallowRef, watch } from 'vue'
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { NAlert, NButton, useDialog, useMessage } from 'naive-ui'
import { v4 as uuidv4 } from 'uuid'
import AppHeader from '../components/layout/AppHeader.vue'
import SearchOmnibar, { type OmnibarFilterState } from '../components/gallery/SearchOmnibar.vue'
import ImageGrid from '../components/gallery/ImageGrid.vue'
import ImageDetailModal from '../components/gallery/ImageDetailModal.vue'
import UploadProgressDock from '../components/upload/UploadProgressDock.vue'
import { searchApi } from '../api/search'
import { imagesApi, type ImageDto, type ImageThumbnailDto } from '../api/images'
import { analysisApi } from '../api/analysis'
import { extractErrorMessage } from '../api/client'
import { useUploadStore } from '../stores/upload'

const message = useMessage()
const dialog = useDialog()
const queryClient = useQueryClient()
const uploadStore = useUploadStore()

const filterState = ref<OmnibarFilterState>({
  query: '',
  mode: 'HYBRID',
  tags: '',
  status: null,
  sortBy: 'createdAt',
  sortDirection: 'DESC',
})

type ActiveQuery =
  | { kind: 'TEXT'; filters: OmnibarFilterState; randomSeed: string }
  | { kind: 'IMAGE'; file: File; threshold: number; seed: string }
  | { kind: 'SIMILAR'; sourceImage: ImageDto; threshold: number; seed: string }

const activeQuery = shallowRef<ActiveQuery>({
  kind: 'TEXT',
  filters: { ...filterState.value },
  randomSeed: uuidv4(),
})

const page = ref(1)
const pageSize = 24
const selectedIds = ref<Set<number>>(new Set())

const { data, isLoading, isError, error, refetch } = useQuery({
  queryKey: ['gallery', activeQuery, page],
  retry: false,
  refetchOnWindowFocus: false,
  queryFn: async () => {
    const q = activeQuery.value
    if (q.kind === 'TEXT') {
      return searchApi.search({
        query: q.filters.query.trim() || undefined,
        mode: q.filters.mode,
        tags: q.filters.tags.trim() || undefined,
        status: q.filters.status ?? undefined,
        sort: `${q.filters.sortBy},${q.filters.sortDirection}`,
        randomSeed: q.randomSeed,
        page: page.value - 1,
        size: pageSize,
      })
    }
    if (q.kind === 'IMAGE') {
      return searchApi.searchByImage(q.file, q.threshold, page.value - 1, pageSize)
    }
    return searchApi.findSimilar(q.sourceImage.id, q.threshold, page.value - 1, pageSize)
  },
})

watch(isError, (failed) => {
  if (failed) {
    message.error(extractErrorMessage(error.value, '检索失败'))
  }
})

// Auto refresh gallery when new uploads complete
watch(
  () => uploadStore.lastCompletedAt,
  (ts) => {
    if (ts > 0 && activeQuery.value.kind === 'TEXT') {
      refetch()
    }
  }
)

const images = computed(() => data.value?.content ?? [])
const hasNext = computed(() => data.value?.hasNext ?? false)
const searchMode = computed(() => data.value?.mode ?? 'BROWSE')
const elapsedMs = computed(() => data.value?.elapsedMs ?? 0)

function triggerTextSearch() {
  page.value = 1
  selectedIds.value = new Set()
  activeQuery.value = {
    kind: 'TEXT',
    filters: { ...filterState.value },
    randomSeed: uuidv4(),
  }
}

function resetAll() {
  filterState.value = {
    query: '',
    mode: 'HYBRID',
    tags: '',
    status: null,
    sortBy: 'createdAt',
    sortDirection: 'DESC',
  }
  triggerTextSearch()
}

function handleImageSearch(payload: { file: File; threshold: number }) {
  page.value = 1
  selectedIds.value = new Set()
  activeQuery.value = {
    kind: 'IMAGE',
    file: payload.file,
    threshold: payload.threshold,
    seed: uuidv4(),
  }
}

function handleFindSimilar(img: ImageDto) {
  page.value = 1
  selectedIds.value = new Set()
  activeQuery.value = {
    kind: 'SIMILAR',
    sourceImage: img,
    threshold: 0.0,
    seed: uuidv4(),
  }
}

// Selection helpers
function toggleSelect(id: number) {
  const next = new Set(selectedIds.value)
  if (next.has(id)) next.delete(id)
  else next.add(id)
  selectedIds.value = next
}

function toggleSelectAll() {
  const next = new Set(selectedIds.value)
  const all = images.value.length > 0 && images.value.every((i) => next.has(i.id))
  if (all) images.value.forEach((i) => next.delete(i.id))
  else images.value.forEach((i) => next.add(i.id))
  selectedIds.value = next
}

function clearSelect() {
  selectedIds.value = new Set()
}

// Batch actions
function handleBatchDelete() {
  const ids = Array.from(selectedIds.value)
  dialog.warning({
    title: '批量删除确认',
    content: `确定永久删除选中的 ${ids.length} 张图片？`,
    positiveText: '删除',
    negativeText: '取消',
    onPositiveClick: async () => {
      try {
        await imagesApi.batchDelete(ids)
        message.success(`已删除 ${ids.length} 张图片`)
        clearSelect()
        refetch()
      } catch (err) {
        message.error(extractErrorMessage(err, '批量删除失败'))
      }
    },
  })
}

async function handleBatchDownload() {
  const ids = Array.from(selectedIds.value)
  const loadingMsg = message.loading('正在打包下载...', { duration: 0 })
  try {
    const blob = await imagesApi.batchDownload(ids)
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = `assets_${Date.now()}.zip`
    document.body.appendChild(a)
    a.click()
    document.body.removeChild(a)
    URL.revokeObjectURL(url)
  } catch (err) {
    message.error(extractErrorMessage(err, '打包下载失败'))
  } finally {
    loadingMsg.destroy()
  }
}

async function handleBatchTags() {
  try {
    const res = await analysisApi.batchTags(Array.from(selectedIds.value))
    message.success(`已提交 ${res.enqueued} 张自动标签任务`)
    clearSelect()
    queryClient.invalidateQueries({ queryKey: ['analysis-summary'] })
  } catch (err) {
    message.error(extractErrorMessage(err, '提交失败'))
  }
}

async function handleBatchVectors() {
  try {
    const res = await analysisApi.batchVectors(Array.from(selectedIds.value))
    message.success(`已提交 ${res.enqueued} 张向量索引任务`)
    clearSelect()
    queryClient.invalidateQueries({ queryKey: ['analysis-summary'] })
  } catch (err) {
    message.error(extractErrorMessage(err, '提交失败'))
  }
}

// Detail modal
const showDetail = ref(false)
const detailImage = ref<ImageDto | null>(null)
const detailLoading = ref(false)

const currentIndex = computed(() =>
  detailImage.value ? images.value.findIndex((i) => i.id === detailImage.value?.id) : -1
)

async function openDetailById(id: number) {
  showDetail.value = true
  detailLoading.value = true
  try {
    detailImage.value = await imagesApi.get(id)
  } catch (err) {
    message.error(extractErrorMessage(err, '加载图片详情失败'))
    showDetail.value = false
  } finally {
    detailLoading.value = false
  }
}

function handleOpenDetail(thumb: ImageThumbnailDto) {
  openDetailById(thumb.id)
}

function handlePrevDetail() {
  if (currentIndex.value > 0) openDetailById(images.value[currentIndex.value - 1]!.id)
}

function handleNextDetail() {
  if (currentIndex.value >= 0 && currentIndex.value < images.value.length - 1) {
    openDetailById(images.value[currentIndex.value + 1]!.id)
  }
}

// Global drag-and-drop & Ctrl+V paste upload
const dragging = ref(false)
let dragCounter = 0

function onDragEnter(e: DragEvent) {
  if (e.dataTransfer?.types.includes('Files')) {
    dragCounter++
    dragging.value = true
  }
}

function onDragLeave() {
  dragCounter = Math.max(0, dragCounter - 1)
  if (dragCounter === 0) dragging.value = false
}

function onDrop(e: DragEvent) {
  dragCounter = 0
  dragging.value = false
  const files = Array.from(e.dataTransfer?.files ?? [])
  const count = uploadStore.enqueueFiles(files)
  if (count > 0) message.info(`已加入 ${count} 张图片到上传队列`)
}

function onGlobalPaste(e: ClipboardEvent) {
  if (showDetail.value) return
  const tag = (e.target as HTMLElement)?.tagName
  if (tag === 'INPUT' || tag === 'TEXTAREA') return
  const files: File[] = []
  for (const item of e.clipboardData?.items ?? []) {
    if (item.type.startsWith('image/')) {
      const f = item.getAsFile()
      if (f) files.push(f)
    }
  }
  if (files.length > 0) {
    const count = uploadStore.enqueueFiles(files)
    if (count > 0) message.info(`已从剪贴板上传 ${count} 张图片`)
  }
}

onMounted(() => window.addEventListener('paste', onGlobalPaste))
onUnmounted(() => window.removeEventListener('paste', onGlobalPaste))
</script>

<template>
  <div
    class="relative flex h-full w-full flex-col"
    @dragenter.prevent="onDragEnter"
    @dragover.prevent
    @dragleave.prevent="onDragLeave"
    @drop.prevent="onDrop"
  >
    <AppHeader @brand-click="resetAll">
      <SearchOmnibar
        v-model="filterState"
        @search="triggerTextSearch"
        @reset="resetAll"
        @image-search="handleImageSearch"
      />
    </AppHeader>

    <!-- Context banners (degraded / similar / image search) -->
    <div v-if="data?.degraded || activeQuery.kind !== 'TEXT'" class="space-y-2 px-4 pt-3">
      <n-alert v-if="data?.degraded && data.degradedReason" type="warning" closable>
        {{ data.degradedReason }}
      </n-alert>

      <div
        v-if="activeQuery.kind === 'SIMILAR'"
        class="flex items-center justify-between rounded-xl border border-sky-200 bg-sky-50 px-3.5 py-2 text-xs dark:border-sky-900 dark:bg-sky-950/40"
      >
        <div class="flex items-center gap-2.5">
          <img :src="activeQuery.sourceImage.thumbnailUrl" class="h-8 w-8 rounded object-cover" />
          <span>正在查看与 <strong>{{ activeQuery.sourceImage.title }}</strong> 相似的图片</span>
        </div>
        <n-button size="tiny" secondary @click="resetAll">返回全部图库</n-button>
      </div>

      <div
        v-else-if="activeQuery.kind === 'IMAGE'"
        class="flex items-center justify-between rounded-xl border border-emerald-200 bg-emerald-50 px-3.5 py-2 text-xs dark:border-emerald-900 dark:bg-emerald-950/40"
      >
        <span>正在查看以图搜图结果：<strong>{{ activeQuery.file.name }}</strong>（相似度 ≥ {{ Math.round(activeQuery.threshold * 100) }}%）</span>
        <n-button size="tiny" secondary @click="resetAll">返回全部图库</n-button>
      </div>
    </div>

    <div class="min-h-0 flex-1">
      <ImageGrid
        :images="images"
        :loading="isLoading"
        :selected-ids="selectedIds"
        :search-mode="searchMode"
        :elapsed-ms="elapsedMs"
        :page="page"
        :has-next="hasNext"
        @open="handleOpenDetail"
        @toggle-select="toggleSelect"
        @toggle-all="toggleSelectAll"
        @clear-select="clearSelect"
        @batch-delete="handleBatchDelete"
        @batch-download="handleBatchDownload"
        @batch-tags="handleBatchTags"
        @batch-vectors="handleBatchVectors"
        @prev-page="page = Math.max(1, page - 1)"
        @next-page="page += 1"
      />
    </div>

    <!-- Detail modal -->
    <ImageDetailModal
      v-model:show="showDetail"
      :image="detailImage"
      :loading="detailLoading"
      :has-prev="currentIndex > 0"
      :has-next="currentIndex >= 0 && currentIndex < images.length - 1"
      @updated="(img) => { detailImage = img; refetch() }"
      @deleted="() => refetch()"
      @find-similar="handleFindSimilar"
      @prev="handlePrevDetail"
      @next="handleNextDetail"
    />

    <!-- Floating upload & AI analysis dock -->
    <UploadProgressDock @analysis-finished="refetch()" />

    <!-- Full-window drag-and-drop overlay -->
    <div
      v-if="dragging"
      class="pointer-events-none fixed inset-0 z-50 flex items-center justify-center bg-emerald-600/20 backdrop-blur-sm"
    >
      <div class="rounded-2xl border-2 border-dashed border-emerald-500 bg-white/95 px-10 py-8 text-center shadow-2xl dark:bg-zinc-900/95">
        <div class="text-lg font-semibold text-emerald-600 dark:text-emerald-400">松开鼠标，立即上传图片</div>
        <div class="mt-1 text-xs text-slate-500">自动去重并交由后台 AI 建立标签与语义索引</div>
      </div>
    </div>
  </div>
</template>
