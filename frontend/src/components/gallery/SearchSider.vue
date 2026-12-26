<script setup lang="ts">
import { onUnmounted, ref, watch } from 'vue'
import {
  NButton,
  NForm,
  NFormItem,
  NIcon,
  NInput,
  NRadioButton,
  NRadioGroup,
  NSelect,
  NSlider,
  NSpace,
  NTabPane,
  NTabs,
  NText,
  useMessage,
} from 'naive-ui'
import { Archive24Regular, Dismiss24Regular, Search24Regular } from '@vicons/fluent'
import type { SearchMode } from '../../api/search'
import TagSearchInput from './TagSearchInput.vue'

export interface GalleryFilterForm {
  query: string
  mode: SearchMode
  tags: string
  status: 'NORMAL' | 'ANALYZING' | 'ERROR' | null
  sortBy: 'createdAt' | 'viewCount' | 'title' | 'random'
  sortDirection: 'ASC' | 'DESC'
}

const props = defineProps<{
  form: GalleryFilterForm
  searchTab: 'TEXT' | 'IMAGE'
}>()

const emit = defineEmits<{
  (e: 'update:form', value: GalleryFilterForm): void
  (e: 'update:searchTab', value: 'TEXT' | 'IMAGE'): void
  (e: 'search-text'): void
  (e: 'search-image', payload: { file: File; threshold: number }): void
  (e: 'reset'): void
}>()

const message = useMessage()
const imageFile = ref<File | null>(null)
const imagePreviewUrl = ref<string | null>(null)
const imageThreshold = ref(0.5)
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

function patch(partial: Partial<GalleryFilterForm>) {
  emit('update:form', { ...props.form, ...partial })
}

function setSearchImage(file: File | null) {
  if (imagePreviewUrl.value) {
    URL.revokeObjectURL(imagePreviewUrl.value)
    imagePreviewUrl.value = null
  }
  imageFile.value = file
  if (file) {
    imagePreviewUrl.value = URL.createObjectURL(file)
  }
  if (fileInputRef.value && !file) {
    fileInputRef.value.value = ''
  }
}

function handleFileInput(e: Event) {
  const f = (e.target as HTMLInputElement).files?.[0]
  if (f && f.type.startsWith('image/')) setSearchImage(f)
}

function handleDrop(e: DragEvent) {
  const f = Array.from(e.dataTransfer?.files ?? []).find((file) => file.type.startsWith('image/'))
  if (f) setSearchImage(f)
}

function handlePaste(e: ClipboardEvent) {
  if (props.searchTab !== 'IMAGE') return
  for (const item of e.clipboardData?.items ?? []) {
    if (item.type.startsWith('image/')) {
      const f = item.getAsFile()
      if (f) {
        setSearchImage(f)
        e.preventDefault()
        break
      }
    }
  }
}

watch(
  () => props.searchTab,
  (tab) => {
    if (tab === 'IMAGE') window.addEventListener('paste', handlePaste)
    else window.removeEventListener('paste', handlePaste)
  },
  { immediate: true }
)

onUnmounted(() => {
  window.removeEventListener('paste', handlePaste)
  if (imagePreviewUrl.value) URL.revokeObjectURL(imagePreviewUrl.value)
})

function handleSubmit() {
  if (props.searchTab === 'TEXT') {
    emit('search-text')
  } else {
    if (!imageFile.value) {
      message.warning('请先选择、拖入或 Ctrl+V 粘贴参考图')
      return
    }
    emit('search-image', { file: imageFile.value, threshold: imageThreshold.value })
  }
}

function handleReset() {
  if (props.searchTab === 'IMAGE') {
    setSearchImage(null)
    imageThreshold.value = 0.5
  }
  emit('reset')
}
</script>

<template>
  <div class="flex flex-col h-full">
    <div class="px-4 py-3.5 border-b border-gray-200 dark:border-neutral-800 flex items-center justify-between">
      <h2 class="text-base font-semibold m-0">检索与筛选</h2>
    </div>

    <div class="flex-1 overflow-y-auto p-4">
      <n-tabs
        type="segment"
        animated
        :value="searchTab"
        @update:value="(v) => emit('update:searchTab', v)"
      >
        <n-tab-pane name="TEXT" tab="文本 / 标签">
          <n-form label-placement="top" :show-feedback="false" class="mt-4">
            <n-space vertical :size="16">
              <n-form-item label="语义 / 关键词">
                <n-input
                  :value="form.query"
                  type="textarea"
                  :autosize="{ minRows: 2, maxRows: 5 }"
                  placeholder="描述画面内容、标题或文件名..."
                  clearable
                  @update:value="(v) => patch({ query: v })"
                  @keydown.enter.exact.prevent="handleSubmit"
                  @keydown.ctrl.enter.prevent="handleSubmit"
                />
              </n-form-item>

              <n-form-item label="检索模式">
                <n-radio-group
                  :value="form.mode"
                  size="small"
                  class="radio-group-full"
                  @update:value="(v) => patch({ mode: v })"
                >
                  <n-radio-button value="HYBRID">混合</n-radio-button>
                  <n-radio-button value="SEMANTIC">语义</n-radio-button>
                  <n-radio-button value="KEYWORD">关键词</n-radio-button>
                </n-radio-group>
              </n-form-item>

              <n-form-item label="标签筛选">
                <TagSearchInput
                  :value="form.tags"
                  placeholder="空格分隔，-排除"
                  :autosize="{ minRows: 2, maxRows: 5 }"
                  @update:value="(v) => patch({ tags: v })"
                  @submit="handleSubmit"
                />
              </n-form-item>

              <n-form-item label="图片状态">
                <n-select
                  :value="form.status"
                  :options="statusOptions"
                  placeholder="全部状态"
                  clearable
                  size="small"
                  @update:value="(v) => patch({ status: v })"
                />
              </n-form-item>

              <div class="grid grid-cols-2 gap-2.5 items-end">
                <n-form-item label="排序依据">
                  <n-select
                    :value="form.sortBy"
                    :options="sortOptions"
                    size="small"
                    @update:value="(v) => patch({ sortBy: v })"
                  />
                </n-form-item>

                <n-form-item label="排序方向">
                  <n-radio-group
                    :value="form.sortDirection"
                    size="small"
                    class="radio-group-full"
                    :disabled="form.sortBy === 'random'"
                    @update:value="(v) => patch({ sortDirection: v })"
                  >
                    <n-radio-button value="ASC">升序</n-radio-button>
                    <n-radio-button value="DESC">降序</n-radio-button>
                  </n-radio-group>
                </n-form-item>
              </div>
            </n-space>
          </n-form>
        </n-tab-pane>

        <n-tab-pane name="IMAGE" tab="以图搜图" display-directive="show">
          <n-form label-placement="top" :show-feedback="false" class="mt-4">
            <n-space vertical :size="16">
              <n-form-item label="参考图片">
                <div
                  class="relative w-full min-h-[184px] flex flex-col items-center justify-center rounded-lg border-2 border-dashed border-gray-300 dark:border-neutral-700 bg-gray-50 dark:bg-neutral-900 p-3 cursor-pointer text-center transition-colors hover:border-emerald-500/60"
                  @click="fileInputRef?.click()"
                  @dragover.prevent
                  @drop.prevent.stop="handleDrop"
                >
                  <template v-if="imagePreviewUrl">
                    <img
                      :src="imagePreviewUrl"
                      alt="参考图"
                      class="max-h-44 max-w-full rounded object-contain"
                    />
                    <n-button
                      circle
                      size="tiny"
                      type="default"
                      class="!absolute top-2 right-2 shadow"
                      aria-label="清除参考图"
                      @click.stop="setSearchImage(null)"
                    >
                      <template #icon><n-icon><Dismiss24Regular /></n-icon></template>
                    </n-button>
                    <n-text depth="3" class="text-[11px] mt-2 truncate max-w-full">
                      {{ imageFile?.name }}
                    </n-text>
                  </template>
                  <template v-else>
                    <n-icon size="36" :depth="3" class="mb-2"><Archive24Regular /></n-icon>
                    <n-text depth="3" class="text-xs">点击选择、拖入或 Ctrl+V 粘贴参考图</n-text>
                  </template>
                  <input ref="fileInputRef" type="file" accept="image/*" class="hidden" @change="handleFileInput" />
                </div>
              </n-form-item>

              <n-form-item label="最低相似度">
                <div class="w-full px-1">
                  <n-slider
                    v-model:value="imageThreshold"
                    :min="0"
                    :max="0.95"
                    :step="0.05"
                    :format-tooltip="(v) => `${Math.round(v * 100)}%`"
                  />
                  <div class="flex justify-between text-xs text-gray-500 mt-1 tabular-nums">
                    <span>0%</span>
                    <span class="font-medium text-emerald-600 dark:text-emerald-400">
                      ≥ {{ Math.round(imageThreshold * 100) }}%
                    </span>
                    <span>95%</span>
                  </div>
                </div>
              </n-form-item>
            </n-space>
          </n-form>
        </n-tab-pane>
      </n-tabs>
    </div>

    <div class="p-3 border-t border-gray-200 dark:border-neutral-800 flex gap-2">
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
