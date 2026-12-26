<script setup lang="ts">
import { computed, h, nextTick, ref, watch } from 'vue'
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { breakpointsTailwind, useBreakpoints } from '@vueuse/core'
import {
  NAlert,
  NButton,
  NDropdown,
  NEmpty,
  NIcon,
  NLayout,
  NLayoutContent,
  NLayoutFooter,
  NLayoutHeader,
  NLayoutSider,
  NSpin,
  NTag,
  NTooltip,
  useDialog,
  useMessage,
} from 'naive-ui'
import { CheckmarkCircle24Filled } from '@vicons/fluent'
import {
  Checkbox,
  ChevronDownOutline,
  DownloadOutline,
  EyeOutline,
  FilterOutline,
  HardwareChipOutline,
  PricetagOutline,
  RefreshOutline,
  SearchOutline,
  SquareOutline,
  TrashOutline,
} from '@vicons/ionicons5'
import SearchSider from '../components/gallery/SearchSider.vue'
import ImageDetail from '../components/gallery/ImageDetail.vue'
import { searchApi, type SearchResult } from '../api/search'
import { imagesApi, type ImageDto, type ImageThumbnailDto } from '../api/images'
import { analysisApi } from '../api/analysis'
import { extractErrorMessage } from '../api/client'
import { useUploadStore } from '../stores/upload'
import { buildHardFilterParams, useGalleryStore } from '../stores/gallery'

const message = useMessage()
const dialog = useDialog()
const queryClient = useQueryClient()
const uploadStore = useUploadStore()
const galleryStore = useGalleryStore()

const breakpoints = useBreakpoints(breakpointsTailwind)
const isMobile = breakpoints.smaller('lg')
if (galleryStore.siderCollapsed === null) {
  galleryStore.siderCollapsed = isMobile.value
}
const collapsed = computed({
  get: () => galleryStore.siderCollapsed ?? isMobile.value,
  set: (v: boolean) => {
    galleryStore.siderCollapsed = v
  },
})
watch(isMobile, (val) => {
  galleryStore.siderCollapsed = val
})

const PAGE_SIZE = 100
const activeQuery = computed(() => galleryStore.activeQuery)
const page = computed({
  get: () => galleryStore.page,
  set: (v: number) => {
    galleryStore.page = v
  },
})

const { data, isLoading, isError, error, refetch } = useQuery({
  queryKey: ['gallery', activeQuery, page],
  retry: false,
  staleTime: Infinity,
  refetchOnMount: false,
  refetchOnWindowFocus: false,
  refetchOnReconnect: false,
  refetchInterval: (query) => {
    const q = activeQuery.value
    if (q.kind === 'TEXT' && q.form.sortBy === 'viewCount') return false
    const list = query.state.data?.content ?? []
    return list.some((img) => img.status === 'ANALYZING') ? 2000 : false
  },
  queryFn: async () => {
    const q = activeQuery.value
    if (q.kind === 'TEXT') {
      return searchApi.search({
        query: q.form.query.trim() || undefined,
        mode: 'SEMANTIC',
        ...buildHardFilterParams(q.form),
        sort: `${q.form.sortBy},${q.form.sortDirection}`,
        randomSeed: q.randomSeed,
        page: page.value - 1,
        size: PAGE_SIZE,
      })
    }
    if (q.kind === 'IMAGE') {
      return searchApi.searchByImage(
        q.file,
        q.threshold,
        page.value - 1,
        PAGE_SIZE,
        buildHardFilterParams(q.form),
        `${q.form.sortBy},${q.form.sortDirection}`,
        q.seed
      )
    }
    return searchApi.findSimilar(q.sourceImage.id, q.threshold, page.value - 1, PAGE_SIZE)
  },
})

watch(isError, (failed) => {
  if (failed) message.error(extractErrorMessage(error.value, '搜索失败'))
})

watch(
  () => uploadStore.lastCompletedAt,
  (ts) => {
    if (ts > 0 && activeQuery.value.kind === 'TEXT') refetch()
  }
)

watch(activeQuery, () => {
  clearSelection()
})

const images = computed(() => data.value?.content ?? [])
const hasNextPage = computed(() => data.value?.hasNext ?? false)
const hasPrevPage = computed(() => page.value > 1)
const searchMode = computed(() => data.value?.mode ?? 'BROWSE')

function handleFindSimilar(source: { id: number; title: string; thumbnailUrl: string }) {
  clearSelection()
  galleryStore.submitFindSimilar(source)
}

function handleSearchByTag(tagName: string) {
  clearSelection()
  galleryStore.searchByTag(tagName)
  if (isMobile.value) collapsed.value = true
}

const statusLabelMap: Record<string, string> = {
  NORMAL: '正常',
  ANALYZING: '分析中',
  ERROR: '异常',
}

const hasActiveTextFilter = computed(() => {
  if (activeQuery.value.kind !== 'TEXT') return false
  const f = activeQuery.value.form
  return Boolean(
    f.query.trim() ||
      f.filename.trim() ||
      f.tags.length > 0 ||
      f.status ||
      f.sizePreset ||
      f.resolutionPreset ||
      (f.orientations.length > 0 && f.orientations.length < 3)
  )
})

function handleReset() {
  clearSelection()
  galleryStore.resetAll()
}

function formatScore(img: ImageThumbnailDto): string | null {
  if (img.score == null) return null
  if (['SEMANTIC', 'IMAGE', 'SIMILAR'].includes(searchMode.value)) {
    return `${Math.round(Math.max(0, Math.min(1, img.score)) * 100)}%`
  }
  return null
}

// ===== Selection, long-press, right-click menu =====
const selectedIds = ref<Set<number>>(new Set())
const isSelectionMode = computed(() => selectedIds.value.size > 0)
const isAllSelected = computed(
  () => images.value.length > 0 && images.value.every((img) => selectedIds.value.has(img.id))
)

function toggleSelection(id: number) {
  const next = new Set(selectedIds.value)
  if (next.has(id)) next.delete(id)
  else next.add(id)
  selectedIds.value = next
}

function clearSelection() {
  selectedIds.value = new Set()
}

function toggleSelectAll() {
  const next = new Set(selectedIds.value)
  if (isAllSelected.value) images.value.forEach((img) => next.delete(img.id))
  else images.value.forEach((img) => next.add(img.id))
  selectedIds.value = next
}

const longPressTimer = ref<ReturnType<typeof setTimeout> | null>(null)
const longPressTriggered = ref(false)

function handlePointerDown(img: ImageThumbnailDto) {
  longPressTriggered.value = false
  longPressTimer.value = setTimeout(() => {
    longPressTriggered.value = true
    if (!selectedIds.value.has(img.id)) toggleSelection(img.id)
  }, 500)
}

function handlePointerUp() {
  if (longPressTimer.value) {
    clearTimeout(longPressTimer.value)
    longPressTimer.value = null
  }
}

function handleImageClick(e: MouseEvent, img: ImageThumbnailDto) {
  if (longPressTriggered.value) {
    longPressTriggered.value = false
    return
  }
  if (e.ctrlKey || e.metaKey || isSelectionMode.value) {
    toggleSelection(img.id)
  } else {
    openDetail(img.id)
  }
}

// Right-click menu
const showDropdown = ref(false)
const dropdownX = ref(0)
const dropdownY = ref(0)
const contextImage = ref<ImageThumbnailDto | null>(null)

function handleContextMenu(e: MouseEvent, img: ImageThumbnailDto) {
  e.preventDefault()
  if (!selectedIds.value.has(img.id)) {
    toggleSelection(img.id)
  }
  showDropdown.value = false
  nextTick().then(() => {
    dropdownX.value = e.clientX
    dropdownY.value = e.clientY
    contextImage.value = img
    showDropdown.value = true
  })
}

function renderIcon(icon: unknown) {
  return () => h(NIcon, null, { default: () => h(icon as never) })
}

const batchActionOptions = computed(() => {
  const count = selectedIds.value.size
  const opts: Array<Record<string, unknown>> = []
  if (!isAllSelected.value && images.value.length > 0) {
    opts.push({ label: '全选本页', key: 'select-all', icon: renderIcon(CheckmarkCircle24Filled) })
    opts.push({ type: 'divider', key: 'd-select' })
  }
  opts.push(
    { label: `批量下载 (${count})`, key: 'batch-download', icon: renderIcon(DownloadOutline) },
    { label: `批量重算标签 (${count})`, key: 'batch-tags', icon: renderIcon(PricetagOutline) },
    { label: `批量重算向量 (${count})`, key: 'batch-vectors', icon: renderIcon(HardwareChipOutline) },
    { type: 'divider', key: 'd-danger' },
    { label: `批量删除 (${count})`, key: 'batch-delete', icon: renderIcon(TrashOutline) },
  )
  return opts
})

const dropdownOptions = computed(() => [
  { label: '查看详情', key: 'view', icon: renderIcon(EyeOutline) },
  { label: '查找相似图片', key: 'similar', icon: renderIcon(SearchOutline) },
  {
    label: contextImage.value && selectedIds.value.has(contextImage.value.id) ? '取消选中' : '选中图片',
    key: 'select',
    icon: renderIcon(CheckmarkCircle24Filled),
  },
  { label: '下载图片', key: 'download', icon: renderIcon(DownloadOutline) },
  { label: '删除图片', key: 'delete', icon: renderIcon(TrashOutline) },
])

function handleBatchMenuSelect(key: string) {
  if (key === 'select-all') toggleSelectAll()
  else if (key === 'batch-download') handleBatchDownload()
  else if (key === 'batch-tags') handleBatchTags()
  else if (key === 'batch-vectors') handleBatchVectors()
  else if (key === 'batch-delete') handleBatchDelete()
}

function handleDropdownSelect(key: string) {
  showDropdown.value = false
  const img = contextImage.value
  if (!img) return
  if (key === 'view') openDetail(img.id)
  else if (key === 'similar') handleFindSimilar(img)
  else if (key === 'select') toggleSelection(img.id)
  else if (key === 'download') {
    const link = document.createElement('a')
    link.href = img.imageUrl
    link.download = `${img.title}.${img.extension}`
    document.body.appendChild(link)
    link.click()
    document.body.removeChild(link)
  } else if (key === 'delete') {
    dialog.warning({
      title: '删除确认',
      content: `确定要删除 "${img.title}" 吗？`,
      positiveText: '确定',
      negativeText: '取消',
      onPositiveClick: async () => {
        try {
          await imagesApi.delete(img.id)
          message.success('删除成功')
          if (selectedIds.value.has(img.id)) toggleSelection(img.id)
          refetch()
        } catch (err) {
          message.error(extractErrorMessage(err, '删除失败'))
        }
      },
    })
  }
}

// Batch actions
function handleBatchDelete() {
  const ids = Array.from(selectedIds.value)
  dialog.warning({
    title: '批量删除确认',
    content: `确定要删除选中的 ${ids.length} 张图片吗？`,
    positiveText: '确定',
    negativeText: '取消',
    onPositiveClick: async () => {
      try {
        await imagesApi.batchDelete(ids)
        message.success('批量删除成功')
        clearSelection()
        refetch()
      } catch (err) {
        message.error(extractErrorMessage(err, '批量删除失败'))
      }
    },
  })
}

async function handleBatchDownload() {
  const loadingMsg = message.loading('正在打包下载...', { duration: 0 })
  try {
    const blob = await imagesApi.batchDownload(Array.from(selectedIds.value))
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
    message.success(`已提交 ${res.enqueued} 个标签生成任务`)
    clearSelection()
    queryClient.invalidateQueries({ queryKey: ['analysis-summary'] })
  } catch (err) {
    message.error(extractErrorMessage(err, '提交失败'))
  }
}

async function handleBatchVectors() {
  try {
    const res = await analysisApi.batchVectors(Array.from(selectedIds.value))
    message.success(`已提交 ${res.enqueued} 个向量计算任务`)
    clearSelection()
    queryClient.invalidateQueries({ queryKey: ['analysis-summary'] })
  } catch (err) {
    message.error(extractErrorMessage(err, '提交失败'))
  }
}

// ===== Detail lightbox =====
const showDetail = ref(false)
const selectedDetailImage = ref<ImageDto | null>(null)
const detailLoading = ref(false)

const currentDetailIndex = computed(() =>
  selectedDetailImage.value ? images.value.findIndex((i) => i.id === selectedDetailImage.value?.id) : -1
)
const hasPrevDetail = computed(() => currentDetailIndex.value > 0)
const hasNextDetail = computed(
  () => currentDetailIndex.value !== -1 && currentDetailIndex.value < images.value.length - 1
)

async function openDetail(id: number) {
  showDetail.value = true
  detailLoading.value = true
  try {
    selectedDetailImage.value = await imagesApi.get(id)
  } catch (err) {
    message.error(extractErrorMessage(err, '获取图片详情失败'))
    showDetail.value = false
  } finally {
    detailLoading.value = false
  }
}

function handlePrevDetail() {
  if (hasPrevDetail.value) openDetail(images.value[currentDetailIndex.value - 1]!.id)
}

function handleNextDetail() {
  if (hasNextDetail.value) openDetail(images.value[currentDetailIndex.value + 1]!.id)
}

function handleDetailUpdated(updated: ImageDto) {
  queryClient.setQueryData<SearchResult<ImageThumbnailDto>>(['gallery', activeQuery.value, page.value], (old) => {
    if (!old) return old
    return {
      ...old,
      content: old.content.map((item) =>
        item.id === updated.id
          ? {
              ...item,
              title: updated.title,
              status: updated.status,
              indexedModelIds: updated.indexedModelIds,
            }
          : item
      ),
    }
  })
}

function handleDetailDeleted() {
  refetch()
}
</script>

<template>
  <n-layout has-sider class="h-full w-full min-h-0 min-w-0 relative">
    <n-layout-sider
      bordered
      collapse-mode="transform"
      :collapsed-width="0"
      :collapsed="collapsed"
      @update:collapsed="(v) => (collapsed = v)"
      content-style="height: 100%; overflow: hidden;"
      :class="isMobile ? 'z-50 absolute h-full shadow-xl' : 'z-10'"
      :width="280"
    >
      <SearchSider @reset="handleReset" />
    </n-layout-sider>

    <div v-if="isMobile && !collapsed" class="absolute inset-0 bg-black/50 z-40" @click="collapsed = true" />

    <n-layout class="h-full w-full min-h-0 min-w-0" content-style="display: flex; flex-direction: column; height: 100%;">
      <!-- 顶部工具栏（极简布局，移动端零重叠；批量操作收拢至右键菜单与下拉菜单） -->
      <n-layout-header bordered class="px-3.5 py-2 flex justify-between items-center gap-2 min-h-[48px]">
        <div class="flex items-center gap-2 min-w-0 flex-1">
          <n-tooltip trigger="hover">
            <template #trigger>
              <n-button quaternary circle size="small" @click="collapsed = !collapsed" aria-label="展开/折叠筛选栏">
                <template #icon><n-icon><FilterOutline /></n-icon></template>
              </n-button>
            </template>
            {{ collapsed ? '展开检索栏' : '收起检索栏' }}
          </n-tooltip>

          <template v-if="isSelectionMode">
            <span class="text-sm font-medium whitespace-nowrap tabular-nums">已选 {{ selectedIds.size }} 项</span>
          </template>
          <template v-else>
            <div v-if="activeQuery.kind === 'SIMILAR'" class="flex items-center gap-2 text-xs min-w-0">
              <img :src="activeQuery.sourceImage.thumbnailUrl" class="h-6 w-6 rounded object-cover shrink-0" />
              <span class="truncate">相似图片：{{ activeQuery.sourceImage.title }}</span>
              <n-button size="tiny" secondary @click="handleReset">返回全部</n-button>
            </div>
            <div v-else-if="activeQuery.kind === 'IMAGE'" class="flex items-center gap-2 text-xs min-w-0">
              <span class="truncate">以图搜图：{{ activeQuery.file.name }}</span>
              <n-button size="tiny" secondary @click="handleReset">返回全部</n-button>
            </div>
            <div v-else-if="hasActiveTextFilter && activeQuery.kind === 'TEXT'" class="flex items-center gap-1.5 min-w-0 overflow-hidden">
              <n-tag v-if="activeQuery.form.query.trim()" size="small" :bordered="false" type="info" class="min-w-0 max-w-[140px] sm:max-w-[180px]">
                <span class="truncate block leading-[1.4]">{{ activeQuery.form.query.trim() }}</span>
              </n-tag>
              <n-tag v-if="activeQuery.form.filename.trim()" size="small" :bordered="false" class="hidden sm:inline-flex min-w-0 max-w-[140px]">
                <span class="truncate block leading-[1.4]">文件名：{{ activeQuery.form.filename.trim() }}</span>
              </n-tag>
              <n-tag v-if="activeQuery.form.tags.length" size="small" :bordered="false" type="success" class="hidden sm:inline-flex shrink-0">
                标签 {{ activeQuery.form.tags.length }} 项
              </n-tag>
              <n-tag v-if="activeQuery.form.status" size="small" :bordered="false" class="hidden md:inline-flex shrink-0">
                状态：{{ statusLabelMap[activeQuery.form.status] || activeQuery.form.status }}
              </n-tag>
              <n-button size="tiny" quaternary class="shrink-0" @click="handleReset">清除筛选</n-button>
            </div>
          </template>
        </div>

        <div class="flex items-center justify-end gap-1.5 shrink-0">
          <n-dropdown
            v-if="isSelectionMode"
            trigger="click"
            placement="bottom-end"
            :options="batchActionOptions"
            @select="handleBatchMenuSelect"
          >
            <n-button size="small" type="primary" secondary>
              批量操作
              <template #icon><n-icon><ChevronDownOutline /></n-icon></template>
            </n-button>
          </n-dropdown>

          <n-button
            v-if="isSelectionMode"
            size="small"
            secondary
            @click="clearSelection"
          >
            退出选中
          </n-button>

          <n-button
            v-else
            size="small"
            secondary
            :disabled="images.length === 0"
            @click="toggleSelectAll"
          >
            全选
          </n-button>

          <n-tooltip v-if="!isSelectionMode" trigger="hover">
            <template #trigger>
              <n-button size="small" quaternary circle :loading="isLoading" @click="refetch()" aria-label="刷新列表">
                <template #icon><n-icon><RefreshOutline /></n-icon></template>
              </n-button>
            </template>
            刷新
          </n-tooltip>
        </div>
      </n-layout-header>

      <!-- 主图库方形网格（零圆角、无边框、2px 细线间隙，100 张/页） -->
      <n-layout-content :native-scrollbar="false" content-style="padding: 2px;" class="flex-1 w-full min-h-0 min-w-0 overflow-hidden">
        <n-alert v-if="data?.degraded && data.degradedReason" type="warning" closable class="m-2">
          {{ data.degradedReason }}
        </n-alert>

        <div v-if="isLoading && !images.length" class="flex justify-center items-center h-full min-h-[260px]">
          <n-spin size="large" />
        </div>

        <div v-else-if="images.length === 0" class="flex justify-center items-center h-full min-h-[260px]">
          <n-empty description="未找到图片，可前往顶部「上传」页面导入图片" />
        </div>

        <div
          v-else
          class="grid w-full min-w-0 grid-cols-2 sm:grid-cols-3 md:grid-cols-3 lg:grid-cols-4 xl:grid-cols-5 2xl:grid-cols-6 gap-[2px]"
        >
          <div
            v-for="image in images"
            :key="image.id"
            class="relative group block w-full min-w-0 aspect-square cursor-pointer rounded-none overflow-hidden bg-gray-200 dark:bg-neutral-900 [content-visibility:auto] [contain-intrinsic-size:240px]"
            :class="selectedIds.has(image.id) ? 'ring-2 ring-inset ring-emerald-500 z-10' : ''"
            @click="handleImageClick($event, image)"
            @pointerdown="handlePointerDown(image)"
            @pointerup="handlePointerUp"
            @pointerleave="handlePointerUp"
            @contextmenu="handleContextMenu($event, image)"
          >
            <img
              :src="image.thumbnailUrl"
              :alt="image.title || 'image'"
              class="block w-full h-full object-cover transition-transform duration-200 select-none"
              :class="selectedIds.has(image.id) ? 'scale-[0.94]' : 'group-hover:scale-[1.03]'"
              loading="lazy"
              decoding="async"
              draggable="false"
            />

            <div v-if="selectedIds.has(image.id)" class="absolute inset-0 bg-emerald-500/15 pointer-events-none" />

            <!-- 选中框（多选模式常驻，平时悬浮显示） -->
            <div
              class="absolute top-2 right-2 z-10 transition-opacity"
              :class="isSelectionMode ? 'opacity-100' : 'opacity-0 group-hover:opacity-100'"
              @click.stop="toggleSelection(image.id)"
            >
              <n-icon
                size="22"
                :class="selectedIds.has(image.id) ? 'text-emerald-500 bg-white rounded-sm' : 'text-white/85 drop-shadow'"
              >
                <Checkbox v-if="selectedIds.has(image.id)" />
                <SquareOutline v-else />
              </n-icon>
            </div>

            <!-- 仅在分析中/异常/有相似度分时显示小角标，正常图片画面零遮挡 -->
            <div class="absolute top-2 left-2 z-10 flex gap-1">
              <span
                v-if="formatScore(image)"
                class="px-1.5 py-0.5 bg-black/65 text-white text-[11px] font-medium backdrop-blur-sm"
              >
                {{ formatScore(image) }}
              </span>
              <span
                v-if="image.status === 'ANALYZING'"
                class="px-1.5 py-0.5 bg-sky-500/90 text-white text-[11px] font-medium"
              >
                分析中
              </span>
              <span
                v-else-if="image.status === 'ERROR'"
                class="px-1.5 py-0.5 bg-amber-500/90 text-black text-[11px] font-medium"
              >
                异常
              </span>
            </div>

            <div class="absolute bottom-0 left-0 right-0 bg-gradient-to-t from-black/75 to-transparent p-2 opacity-0 group-hover:opacity-100 transition-opacity">
              <p class="text-white text-xs truncate m-0">{{ image.title }}</p>
            </div>
          </div>
        </div>
      </n-layout-content>

      <!-- 底部分页栏（固定 100 张/页，不显示耗时） -->
      <n-layout-footer bordered class="px-3 py-2">
        <div class="flex justify-center items-center gap-3">
          <n-button size="small" secondary :disabled="!hasPrevPage || isLoading" @click="page -= 1">上一页</n-button>
          <span class="text-xs text-gray-500 tabular-nums whitespace-nowrap">
            第 {{ page }} 页 · {{ images.length }} 张
          </span>
          <n-button size="small" secondary :disabled="!hasNextPage || isLoading" @click="page += 1">下一页</n-button>
        </div>
      </n-layout-footer>
    </n-layout>

    <ImageDetail
      v-if="showDetail"
      v-model:show="showDetail"
      v-model:image="selectedDetailImage"
      :loading="detailLoading"
      :has-prev="hasPrevDetail"
      :has-next="hasNextDetail"
      @prev="handlePrevDetail"
      @next="handleNextDetail"
      @find-similar="handleFindSimilar"
      @search-tag="handleSearchByTag"
      @updated="handleDetailUpdated"
      @deleted="handleDetailDeleted"
    />

    <n-dropdown
      placement="bottom-start"
      trigger="manual"
      :x="dropdownX"
      :y="dropdownY"
      :options="dropdownOptions"
      :show="showDropdown"
      :on-clickoutside="() => (showDropdown = false)"
      @select="handleDropdownSelect"
    />
  </n-layout>
</template>
