<script setup lang="ts">
import { onUnmounted, ref, watch } from 'vue'
import {
  NButton,
  NIcon,
  NInput,
  NRadioButton,
  NRadioGroup,
  NSelect,
  NSlider,
  NTabPane,
  NTabs,
  NTag,
  NText,
  NTooltip,
  useMessage,
} from 'naive-ui'
import { Archive24Regular, Dismiss24Regular, Search24Regular } from '@vicons/fluent'
import { useGalleryStore } from '../../stores/gallery'
import TagSearchInput from './TagSearchInput.vue'

const emit = defineEmits<{
  (e: 'search-text'): void
  (e: 'search-image'): void
  (e: 'reset'): void
}>()

const message = useMessage()
const galleryStore = useGalleryStore()
const fileInputRef = ref<HTMLInputElement | null>(null)

const statusOptions = [
  { label: '正常', value: 'NORMAL' },
  { label: '分析中', value: 'ANALYZING' },
  { label: '异常', value: 'ERROR' },
]

const sortOptions = [
  { label: '创建时间', value: 'createdAt' },
  { label: '查看次数', value: 'viewCount' },
  { label: '标题', value: 'title' },
  { label: '随机', value: 'random' },
]

function clearReferenceImage() {
  galleryStore.setSearchImage(null)
  if (fileInputRef.value) fileInputRef.value.value = ''
}

function handleFileInput(e: Event) {
  const f = (e.target as HTMLInputElement).files?.[0]
  if (f && f.type.startsWith('image/')) {
    galleryStore.setSearchImage(f)
  }
}

function handleDrop(e: DragEvent) {
  const f = Array.from(e.dataTransfer?.files ?? []).find((file) => file.type.startsWith('image/'))
  if (f) galleryStore.setSearchImage(f)
}

function handlePaste(e: ClipboardEvent) {
  if (galleryStore.searchTab !== 'IMAGE') return
  const targetTag = (e.target as HTMLElement)?.tagName
  if (targetTag === 'INPUT' || targetTag === 'TEXTAREA') return
  for (const item of e.clipboardData?.items ?? []) {
    if (item.type.startsWith('image/')) {
      const f = item.getAsFile()
      if (f) {
        galleryStore.setSearchImage(f)
        e.preventDefault()
        break
      }
    }
  }
}

watch(
  () => galleryStore.searchTab,
  (tab) => {
    if (tab === 'IMAGE') window.addEventListener('paste', handlePaste)
    else window.removeEventListener('paste', handlePaste)
  },
  { immediate: true }
)

onUnmounted(() => {
  window.removeEventListener('paste', handlePaste)
})

function handleSubmit() {
  if (galleryStore.searchTab === 'TEXT') {
    emit('search-text')
  } else {
    if (!galleryStore.imageFile) {
      message.warning('请先选择、拖入或 Ctrl+V 粘贴参考图')
      return
    }
    emit('search-image')
  }
}

function handleReset() {
  if (fileInputRef.value) fileInputRef.value.value = ''
  emit('reset')
}
</script>

<template>
  <div class="flex flex-col h-full min-h-0">
    <!-- 顶部标题 -->
    <div class="px-4 py-3 border-b border-gray-200 dark:border-neutral-800 shrink-0 flex items-center justify-between">
      <h2 class="text-sm font-semibold m-0">检索与筛选</h2>
    </div>

    <!-- 可滚动内容区：1. 文本/以图搜图检索 → 2. 排序方式 → 3. 标签筛选（最下方） -->
    <div class="flex-1 min-h-0 overflow-y-auto p-3.5 space-y-4">
      <!-- ① 文本 / 以图搜图检索（切换不影响下方排序和标签） -->
      <section class="space-y-3">
        <n-tabs
          type="segment"
          size="small"
          animated
          :value="galleryStore.searchTab"
          @update:value="(v) => (galleryStore.searchTab = v)"
        >
          <n-tab-pane name="TEXT" tab="文本检索">
            <div class="pt-2.5">
              <n-input
                v-model:value="galleryStore.query"
                type="textarea"
                :autosize="{ minRows: 2, maxRows: 4 }"
                placeholder="描述画面内容、标题或文件名..."
                clearable
                @keydown.enter.exact.prevent="handleSubmit"
                @keydown.ctrl.enter.prevent="handleSubmit"
              />
            </div>
          </n-tab-pane>

          <n-tab-pane name="IMAGE" tab="以图搜图" display-directive="show">
            <div class="pt-2.5 space-y-3">
              <div
                class="relative w-full min-h-[144px] flex flex-col items-center justify-center rounded-lg border-2 border-dashed border-gray-300 dark:border-neutral-700 bg-gray-50 dark:bg-neutral-900 p-2.5 cursor-pointer text-center transition-colors hover:border-emerald-500/60"
                @click="fileInputRef?.click()"
                @dragover.prevent
                @drop.prevent.stop="handleDrop"
              >
                <template v-if="galleryStore.imagePreviewUrl">
                  <img
                    :src="galleryStore.imagePreviewUrl"
                    alt="参考图"
                    class="max-h-36 max-w-full rounded object-contain"
                  />
                  <n-button
                    circle
                    size="tiny"
                    type="default"
                    class="!absolute top-1.5 right-1.5 shadow"
                    aria-label="清除参考图"
                    @click.stop="clearReferenceImage"
                  >
                    <template #icon><n-icon><Dismiss24Regular /></n-icon></template>
                  </n-button>
                  <n-text depth="3" class="text-[11px] mt-1.5 truncate max-w-full">
                    {{ galleryStore.imageFile?.name }}
                  </n-text>
                </template>
                <template v-else>
                  <n-icon size="30" :depth="3" class="mb-1.5"><Archive24Regular /></n-icon>
                  <n-text depth="3" class="text-xs">点击选择、拖入或粘贴参考图</n-text>
                </template>
                <input ref="fileInputRef" type="file" accept="image/*" class="hidden" @change="handleFileInput" />
              </div>

              <div>
                <div class="flex items-center justify-between text-xs mb-1">
                  <span class="text-gray-500 dark:text-neutral-400">最低相似度</span>
                  <span class="font-medium text-emerald-600 dark:text-emerald-400 tabular-nums">
                    ≥ {{ Math.round(galleryStore.imageThreshold * 100) }}%
                  </span>
                </div>
                <n-slider
                  v-model:value="galleryStore.imageThreshold"
                  :min="0"
                  :max="0.95"
                  :step="0.05"
                  :format-tooltip="(v) => `${Math.round(v * 100)}%`"
                />
              </div>
            </div>
          </n-tab-pane>
        </n-tabs>
      </section>

      <!-- ② 排序方式与状态 -->
      <section class="border-t border-gray-200 dark:border-neutral-800 pt-3.5 space-y-2.5">
        <div class="text-xs font-semibold text-gray-500 dark:text-neutral-400">排序方式</div>

        <div class="grid grid-cols-2 gap-2">
          <n-select
            v-model:value="galleryStore.sortBy"
            :options="sortOptions"
            size="small"
            :disabled="galleryStore.searchTab === 'IMAGE'"
          />
          <n-radio-group
            v-model:value="galleryStore.sortDirection"
            size="small"
            class="radio-group-full"
            :disabled="galleryStore.searchTab === 'IMAGE' || galleryStore.sortBy === 'random'"
          >
            <n-radio-button value="ASC">升序</n-radio-button>
            <n-radio-button value="DESC">降序</n-radio-button>
          </n-radio-group>
        </div>

        <n-select
          v-model:value="galleryStore.status"
          :options="statusOptions"
          placeholder="图片状态：全部"
          clearable
          size="small"
        />
      </section>

      <!-- ③ 标签筛选（位于最下方，新增标签不会顶走上方控件） -->
      <section class="border-t border-gray-200 dark:border-neutral-800 pt-3.5 space-y-2.5">
        <div class="flex items-center justify-between gap-2">
          <div class="flex items-center gap-1.5">
            <span class="text-xs font-semibold text-gray-500 dark:text-neutral-400">标签筛选</span>
            <span
              v-if="galleryStore.tags.length"
              class="px-1.5 py-0.5 rounded-full bg-gray-100 dark:bg-neutral-800 text-[11px] text-gray-600 dark:text-neutral-300 tabular-nums leading-none"
            >
              {{ galleryStore.tags.length }}
            </span>
          </div>
          <n-button
            v-if="galleryStore.tags.length"
            size="tiny"
            quaternary
            @click="galleryStore.clearTags()"
          >
            清空
          </n-button>
        </div>

        <TagSearchInput
          @add="(raw) => galleryStore.addTagsFromInput(raw)"
          @submit="handleSubmit"
        />

        <div v-if="galleryStore.tags.length" class="flex flex-wrap gap-1.5 pt-0.5">
          <n-tooltip v-for="token in galleryStore.tags" :key="token" trigger="hover" placement="top">
            <template #trigger>
              <n-tag
                size="small"
                round
                closable
                :bordered="false"
                :type="token.startsWith('-') ? 'error' : 'success'"
                class="cursor-pointer select-none max-w-full"
                @click="galleryStore.toggleTagExclude(token)"
                @close="galleryStore.removeTag(token)"
              >
                <span class="truncate block max-w-[200px]">{{ token }}</span>
              </n-tag>
            </template>
            {{ token.startsWith('-') ? '排除该标签（点击切换为包含）' : '包含该标签（点击切换为排除）' }}
          </n-tooltip>
        </div>

        <div v-else class="text-[11px] text-gray-400 dark:text-neutral-500 leading-relaxed">
          输入标签后按回车或点击 + 加入列表，支持 -排除
        </div>
      </section>
    </div>

    <!-- 底部固定操作栏 -->
    <div class="p-3 border-t border-gray-200 dark:border-neutral-800 shrink-0 flex gap-2">
      <n-button type="primary" class="flex-1" @click="handleSubmit">
        <template #icon><n-icon><Search24Regular /></n-icon></template>
        搜索
      </n-button>
      <n-button secondary class="flex-1" @click="handleReset">
        <template #icon><n-icon><Dismiss24Regular /></n-icon></template>
        重置
      </n-button>
    </div>
  </div>
</template>
