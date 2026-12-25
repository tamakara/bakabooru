<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import {
  NBadge,
  NButton,
  NIcon,
  NInput,
  NModal,
  NPopover,
  NRadioButton,
  NRadioGroup,
  NSelect,
  NSlider,
  NTooltip,
  useMessage,
} from 'naive-ui'
import {
  Camera24Regular as ImageSearchIcon,
  Filter24Regular as FilterIcon,
  Search24Regular as SearchIcon,
} from '@vicons/fluent'
import type { SearchMode } from '../../api/search'
import TagSearchInput from './TagSearchInput.vue'

export interface OmnibarFilterState {
  query: string
  mode: SearchMode
  tags: string
  status: 'NORMAL' | 'ANALYZING' | 'ERROR' | null
  sortBy: 'createdAt' | 'viewCount' | 'title' | 'random'
  sortDirection: 'ASC' | 'DESC'
}

const props = defineProps<{
  modelValue: OmnibarFilterState
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', value: OmnibarFilterState): void
  (e: 'search'): void
  (e: 'reset'): void
  (e: 'image-search', payload: { file: File; threshold: number }): void
}>()

const message = useMessage()
const showImageModal = ref(false)
const imageSearchFile = ref<File | null>(null)
const imagePreviewUrl = ref<string | null>(null)
const imageThreshold = ref(0.5)
const fileInputRef = ref<HTMLInputElement | null>(null)

function patch(partial: Partial<OmnibarFilterState>) {
  emit('update:modelValue', { ...props.modelValue, ...partial })
}

const activeFilterCount = computed(() => {
  let count = 0
  if (props.modelValue.tags.trim()) count++
  if (props.modelValue.status) count++
  if (props.modelValue.mode !== 'HYBRID') count++
  if (props.modelValue.sortBy !== 'createdAt' || props.modelValue.sortDirection !== 'DESC') count++
  return count
})

const statusOptions = [
  { label: '正常', value: 'NORMAL' },
  { label: '分析中', value: 'ANALYZING' },
  { label: '异常', value: 'ERROR' },
]

const sortOptions = [
  { label: '最新上传', value: 'createdAt' },
  { label: '查看最多', value: 'viewCount' },
  { label: '标题排序', value: 'title' },
  { label: '随机漫游', value: 'random' },
]

function setSearchFile(file: File | null) {
  if (imagePreviewUrl.value) {
    URL.revokeObjectURL(imagePreviewUrl.value)
    imagePreviewUrl.value = null
  }
  imageSearchFile.value = file
  if (file) {
    imagePreviewUrl.value = URL.createObjectURL(file)
  }
}

function handleFileSelect(e: Event) {
  const f = (e.target as HTMLInputElement).files?.[0]
  if (f && f.type.startsWith('image/')) setSearchFile(f)
}

function handleModalDrop(e: DragEvent) {
  const f = Array.from(e.dataTransfer?.files || []).find((file) => file.type.startsWith('image/'))
  if (f) setSearchFile(f)
}

function handleModalPaste(e: ClipboardEvent) {
  if (!showImageModal.value) return
  const items = e.clipboardData?.items
  if (!items) return
  for (const item of items) {
    if (item.type.startsWith('image/')) {
      const file = item.getAsFile()
      if (file) {
        setSearchFile(file)
        e.preventDefault()
        break
      }
    }
  }
}

watch(showImageModal, (open) => {
  if (open) {
    window.addEventListener('paste', handleModalPaste)
  } else {
    window.removeEventListener('paste', handleModalPaste)
  }
})

onUnmounted(() => {
  window.removeEventListener('paste', handleModalPaste)
  if (imagePreviewUrl.value) URL.revokeObjectURL(imagePreviewUrl.value)
})

function submitImageSearch() {
  if (!imageSearchFile.value) {
    message.warning('请先选择、拖入或 Ctrl+V 粘贴一张参考图')
    return
  }
  emit('image-search', { file: imageSearchFile.value, threshold: imageThreshold.value })
  showImageModal.value = false
}
</script>

<template>
  <div class="flex w-full max-w-2xl items-center gap-1.5">
    <n-input
      :value="modelValue.query"
      placeholder="输入中文语义描述、文件名或标签，回车搜索..."
      clearable
      round
      size="medium"
      @update:value="(v) => patch({ query: v })"
      @keydown.enter="emit('search')"
      @clear="patch({ query: '' }); emit('search')"
    >
      <template #prefix>
        <n-icon class="text-slate-400"><SearchIcon /></n-icon>
      </template>
      <template #suffix>
        <div class="flex items-center gap-0.5">
          <n-tooltip trigger="hover">
            <template #trigger>
              <n-button text size="small" class="px-1" @click="showImageModal = true">
                <template #icon><n-icon size="18"><ImageSearchIcon /></n-icon></template>
              </n-button>
            </template>
            以图搜图（支持粘贴截图）
          </n-tooltip>

          <n-popover trigger="click" placement="bottom-end" :width="320">
            <template #trigger>
              <n-badge :value="activeFilterCount" :show="activeFilterCount > 0" :max="9" size="small">
                <n-button text size="small" class="px-1">
                  <template #icon><n-icon size="18"><FilterIcon /></n-icon></template>
                </n-button>
              </n-badge>
            </template>

            <div class="space-y-3.5 p-1">
              <div class="flex items-center justify-between">
                <span class="text-sm font-medium">检索筛选</span>
                <n-button text size="tiny" type="primary" @click="emit('reset')">重置全部</n-button>
              </div>

              <div class="space-y-1">
                <div class="text-xs text-slate-500">文本检索模式</div>
                <n-radio-group
                  :value="modelValue.mode"
                  size="small"
                  class="w-full"
                  @update:value="(v) => { patch({ mode: v }); emit('search') }"
                >
                  <n-radio-button value="HYBRID">混合 (RRF)</n-radio-button>
                  <n-radio-button value="SEMANTIC">纯语义</n-radio-button>
                  <n-radio-button value="KEYWORD">关键词</n-radio-button>
                </n-radio-group>
              </div>

              <div class="space-y-1">
                <div class="text-xs text-slate-500">标签筛选</div>
                <TagSearchInput
                  :value="modelValue.tags"
                  @update:value="(v) => patch({ tags: v })"
                  @submit="emit('search')"
                />
              </div>

              <div class="grid grid-cols-2 gap-2">
                <div class="space-y-1">
                  <div class="text-xs text-slate-500">排序方式（无搜索词）</div>
                  <n-select
                    :value="modelValue.sortBy"
                    :options="sortOptions"
                    size="small"
                    @update:value="(v) => { patch({ sortBy: v }); emit('search') }"
                  />
                </div>
                <div class="space-y-1">
                  <div class="text-xs text-slate-500">状态</div>
                  <n-select
                    :value="modelValue.status"
                    :options="statusOptions"
                    placeholder="全部状态"
                    size="small"
                    clearable
                    @update:value="(v) => { patch({ status: v }); emit('search') }"
                  />
                </div>
              </div>

              <div class="flex justify-end pt-1">
                <n-button type="primary" size="small" @click="emit('search')">应用筛选</n-button>
              </div>
            </div>
          </n-popover>
        </div>
      </template>
    </n-input>

    <!-- Image search modal -->
    <n-modal v-model:show="showImageModal" preset="card" title="以图搜图" style="width: 440px; max-width: 92vw">
      <div class="space-y-4">
        <div
          class="flex h-48 cursor-pointer flex-col items-center justify-center rounded-xl border-2 border-dashed border-slate-300 bg-slate-50 p-4 text-center transition hover:border-emerald-500 dark:border-zinc-700 dark:bg-zinc-900"
          @click="fileInputRef?.click()"
          @dragover.prevent
          @drop.prevent="handleModalDrop"
        >
          <img
            v-if="imagePreviewUrl"
            :src="imagePreviewUrl"
            alt="参考图"
            class="max-h-40 max-w-full rounded-lg object-contain"
          />
          <template v-else>
            <n-icon size="36" class="mb-2 text-slate-400"><ImageSearchIcon /></n-icon>
            <div class="text-sm font-medium">点击选择、拖拽图片，或直接 Ctrl+V 粘贴</div>
            <div class="mt-1 text-xs text-slate-400">支持 JPG / PNG / WebP</div>
          </template>
          <input ref="fileInputRef" type="file" accept="image/*" class="hidden" @change="handleFileSelect" />
        </div>

        <div class="space-y-1">
          <div class="flex justify-between text-xs text-slate-500">
            <span>最低相似度阈值</span>
            <span>{{ Math.round(imageThreshold * 100) }}%</span>
          </div>
          <n-slider v-model:value="imageThreshold" :min="0" :max="0.95" :step="0.05" />
        </div>

        <div class="flex justify-end gap-2">
          <n-button v-if="imageSearchFile" size="small" @click="setSearchFile(null)">清除图片</n-button>
          <n-button type="primary" size="small" @click="submitImageSearch">开始搜索</n-button>
        </div>
      </div>
    </n-modal>
  </div>
</template>
