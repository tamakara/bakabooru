<script setup lang="ts">
import { computed } from 'vue'
import { NButton, NEmpty, NIcon, NSpin, NTag } from 'naive-ui'
import {
  CheckmarkCircle24Filled as CheckedIcon,
  Circle24Regular as UncheckedIcon,
  Delete24Regular as DeleteIcon,
  ArrowDownload24Regular as DownloadIcon,
  Tag24Regular as TagIcon,
  Sparkle24Regular as VectorIcon,
} from '@vicons/fluent'
import type { ImageThumbnailDto } from '../../api/images'

const props = defineProps<{
  images: ImageThumbnailDto[]
  loading: boolean
  selectedIds: Set<number>
  searchMode: string
  elapsedMs: number
  page: number
  hasNext: boolean
}>()

const emit = defineEmits<{
  (e: 'open', image: ImageThumbnailDto): void
  (e: 'toggle-select', id: number): void
  (e: 'toggle-all'): void
  (e: 'clear-select'): void
  (e: 'batch-delete'): void
  (e: 'batch-download'): void
  (e: 'batch-tags'): void
  (e: 'batch-vectors'): void
  (e: 'prev-page'): void
  (e: 'next-page'): void
}>()

const isSelecting = computed(() => props.selectedIds.size > 0)
const isAllSelected = computed(
  () => props.images.length > 0 && props.images.every((img) => props.selectedIds.has(img.id))
)

function handleCardClick(e: MouseEvent, img: ImageThumbnailDto) {
  if (e.ctrlKey || e.metaKey || isSelecting.value) {
    emit('toggle-select', img.id)
  } else {
    emit('open', img)
  }
}

function formatScore(img: ImageThumbnailDto): string | null {
  if (img.score == null) return null
  if (props.searchMode === 'SEMANTIC' || props.searchMode === 'IMAGE' || props.searchMode === 'SIMILAR') {
    return `${Math.round(Math.max(0, Math.min(1, img.score)) * 100)}%`
  }
  if (props.searchMode === 'HYBRID') {
    return `RRF ${(img.score * 100).toFixed(1)}`
  }
  return null
}
</script>

<template>
  <div class="flex h-full min-h-0 flex-col">
    <!-- Batch selection bar -->
    <div
      v-if="isSelecting"
      class="mx-4 mt-3 flex flex-wrap items-center justify-between gap-2 rounded-xl border border-emerald-200 bg-emerald-50/90 px-4 py-2 dark:border-emerald-900 dark:bg-emerald-950/50"
    >
      <div class="flex items-center gap-3 text-sm font-medium">
        <span>已选择 {{ selectedIds.size }} 张</span>
        <n-button text size="small" type="primary" @click="emit('toggle-all')">
          {{ isAllSelected ? '取消本页全选' : '全选本页' }}
        </n-button>
        <n-button text size="small" @click="emit('clear-select')">退出多选</n-button>
      </div>
      <div class="flex flex-wrap items-center gap-1.5">
        <n-button size="tiny" secondary @click="emit('batch-download')">
          <template #icon><n-icon><DownloadIcon /></n-icon></template>
          打包下载
        </n-button>
        <n-button size="tiny" secondary @click="emit('batch-tags')">
          <template #icon><n-icon><TagIcon /></n-icon></template>
          生成标签
        </n-button>
        <n-button size="tiny" secondary @click="emit('batch-vectors')">
          <template #icon><n-icon><VectorIcon /></n-icon></template>
          建立索引
        </n-button>
        <n-button size="tiny" type="error" secondary @click="emit('batch-delete')">
          <template #icon><n-icon><DeleteIcon /></n-icon></template>
          删除
        </n-button>
      </div>
    </div>

    <!-- Main scrollable grid -->
    <div class="min-h-0 flex-1 overflow-y-auto px-4 py-4">
      <n-spin :show="loading" class="min-h-[240px]">
        <div
          v-if="images.length > 0"
          class="grid grid-cols-2 gap-3 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 xl:grid-cols-6"
        >
          <div
            v-for="img in images"
            :key="img.id"
            class="group relative aspect-square cursor-pointer overflow-hidden rounded-xl border bg-slate-200/70 transition dark:bg-zinc-900"
            :class="selectedIds.has(img.id)
              ? 'border-emerald-500 ring-2 ring-emerald-500/40'
              : 'border-slate-200/80 hover:border-slate-300 hover:shadow-md dark:border-zinc-800 dark:hover:border-zinc-700'"
            @click="handleCardClick($event, img)"
          >
            <img
              :src="img.thumbnailUrl"
              :alt="img.title"
              loading="lazy"
              class="h-full w-full object-cover transition duration-300 group-hover:scale-[1.03]"
            />

            <!-- Select toggle top-left -->
            <button
              type="button"
              class="absolute left-2 top-2 rounded-full bg-black/45 p-0.5 text-white backdrop-blur transition"
              :class="selectedIds.has(img.id) ? 'opacity-100 text-emerald-400' : 'opacity-0 group-hover:opacity-100'"
              @click.stop="emit('toggle-select', img.id)"
            >
              <n-icon size="20">
                <CheckedIcon v-if="selectedIds.has(img.id)" />
                <UncheckedIcon v-else />
              </n-icon>
            </button>

            <!-- Top-right badge: score or status -->
            <div class="absolute right-2 top-2 flex items-center gap-1">
              <span
                v-if="formatScore(img)"
                class="rounded-md bg-black/65 px-1.5 py-0.5 text-[11px] font-medium text-emerald-300 backdrop-blur"
              >
                {{ formatScore(img) }}
              </span>
              <span
                v-if="img.status === 'ANALYZING'"
                class="rounded-md bg-sky-500/90 px-1.5 py-0.5 text-[10px] font-medium text-white"
              >
                分析中
              </span>
              <span
                v-else-if="img.status === 'ERROR'"
                class="rounded-md bg-amber-500/90 px-1.5 py-0.5 text-[10px] font-medium text-black"
              >
                异常
              </span>
            </div>

            <!-- Hover bottom gradient title -->
            <div class="pointer-events-none absolute inset-x-0 bottom-0 bg-gradient-to-t from-black/75 via-black/30 to-transparent px-2.5 pb-2 pt-6 opacity-0 transition group-hover:opacity-100">
              <div class="truncate text-xs font-medium text-white">{{ img.title }}</div>
              <div class="text-[10px] text-white/75">{{ img.width }} × {{ img.height }} · {{ img.extension.toUpperCase() }}</div>
            </div>
          </div>
        </div>

        <div v-else-if="!loading" class="flex flex-col items-center justify-center py-24">
          <n-empty description="暂无匹配图片，直接拖拽或 Ctrl+V 粘贴图片即可上传" />
        </div>
      </n-spin>
    </div>

    <!-- Clean pagination footer -->
    <div class="flex shrink-0 items-center justify-between border-t border-slate-200/80 bg-white/80 px-4 py-2 text-xs text-slate-500 dark:border-zinc-800 dark:bg-zinc-900/80">
      <div class="flex items-center gap-2">
        <n-tag size="tiny" :bordered="false">{{ searchMode }}</n-tag>
        <span>本页 {{ images.length }} 张 · {{ elapsedMs }} ms</span>
      </div>
      <div class="flex items-center gap-2">
        <n-button size="tiny" secondary :disabled="page <= 1" @click="emit('prev-page')">上一页</n-button>
        <span>第 {{ page }} 页</span>
        <n-button size="tiny" secondary :disabled="!hasNext" @click="emit('next-page')">下一页</n-button>
      </div>
    </div>
  </div>
</template>
