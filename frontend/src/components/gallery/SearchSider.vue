<script setup lang="ts">
import { onUnmounted, ref, watch } from 'vue'
import {
  NButton,
  NCheckbox,
  NCheckboxGroup,
  NCollapse,
  NCollapseItem,
  NIcon,
  NInput,
  NRadioButton,
  NRadioGroup,
  NSelect,
  NSlider,
  NTag,
  NText,
  NTooltip,
} from 'naive-ui'
import { Archive24Regular, Dismiss24Regular, Search24Regular } from '@vicons/fluent'
import { FILE_SIZE_OPTIONS, RESOLUTION_OPTIONS, useGalleryStore } from '../../stores/gallery'
import TagSearchInput from './TagSearchInput.vue'

const emit = defineEmits<{
  (e: 'reset'): void
}>()

const galleryStore = useGalleryStore()
const fileInputRef = ref<HTMLInputElement | null>(null)

const statusOptions = [
  { label: '正常', value: 'NORMAL' },
  { label: '分析中', value: 'ANALYZING' },
  { label: '异常', value: 'ERROR' },
]

const sortOptions = [
  { label: '相似度', value: 'similarity' },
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

function handleImmediateSearch() {
  galleryStore.submitCurrentMode()
}

function handleReset() {
  if (fileInputRef.value) fileInputRef.value.value = ''
  emit('reset')
}
</script>

<template>
  <div class="flex flex-col h-full min-h-0 overflow-hidden">
    <!-- 可滚动主体：1. 检索与排序 → 2. 属性 → 3. 标签（均支持展开/折叠） -->
    <div class="flex-1 min-h-0 overflow-y-auto px-3.5 py-2">
      <n-collapse v-model:expanded-names="galleryStore.expandedSections" display-directive="show">
        <!-- ① 检索与排序（内容检索常驻可见，命中结果支持按任意字段重排） -->
        <n-collapse-item title="检索与排序" name="sort">
          <div class="space-y-2.5 pb-1">
            <n-radio-group
              v-model:value="galleryStore.searchTab"
              size="small"
              class="radio-group-full"
            >
              <n-radio-button value="TEXT">语义检索</n-radio-button>
              <n-radio-button value="IMAGE">以图搜图</n-radio-button>
            </n-radio-group>

            <div v-show="galleryStore.searchTab === 'TEXT'">
              <n-input
                v-model:value="galleryStore.query"
                type="textarea"
                :autosize="{ minRows: 2, maxRows: 5 }"
                placeholder="输入画面内容描述..."
                clearable
                @keydown.enter.exact.prevent="handleImmediateSearch"
                @keydown.ctrl.enter.prevent="handleImmediateSearch"
              />
            </div>

            <div v-show="galleryStore.searchTab === 'IMAGE'" class="space-y-2.5">
              <div
                class="relative w-full min-h-[136px] flex flex-col items-center justify-center rounded-lg border-2 border-dashed border-gray-300 dark:border-neutral-700 bg-gray-50 dark:bg-neutral-900 p-2.5 cursor-pointer text-center transition-colors hover:border-emerald-500/60"
                @click="fileInputRef?.click()"
                @dragover.prevent
                @drop.prevent.stop="handleDrop"
              >
                <template v-if="galleryStore.imagePreviewUrl">
                  <img
                    :src="galleryStore.imagePreviewUrl"
                    alt="参考图"
                    class="max-h-32 max-w-full rounded object-contain"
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
                  <n-icon size="28" :depth="3" class="mb-1.5"><Archive24Regular /></n-icon>
                  <n-text depth="3" class="text-xs">点击、拖入或粘贴参考图</n-text>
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

            <div class="grid grid-cols-2 gap-2 pt-1">
              <n-select
                v-model:value="galleryStore.sortBy"
                :options="sortOptions"
                size="small"
              />
              <n-radio-group
                :value="galleryStore.sortBy === 'random' ? null : galleryStore.sortDirection"
                size="small"
                class="radio-group-full"
                :disabled="galleryStore.sortBy === 'random'"
                @update:value="(v) => { if (v) galleryStore.sortDirection = v }"
              >
                <n-radio-button value="ASC">升序</n-radio-button>
                <n-radio-button value="DESC">降序</n-radio-button>
              </n-radio-group>
            </div>
          </div>
        </n-collapse-item>

        <!-- ② 属性（文件大小、分辨率、画面方向、图片状态） -->
        <n-collapse-item title="属性" name="filters">
          <template #header-extra>
            <div v-if="galleryStore.activeAttributeFilterCount > 0" class="flex items-center gap-1.5" @click.stop>
              <span class="px-1.5 py-0.5 rounded-full bg-emerald-500/15 text-emerald-600 dark:text-emerald-400 text-[11px] tabular-nums leading-none">
                {{ galleryStore.activeAttributeFilterCount }}
              </span>
              <n-button size="tiny" quaternary @click="galleryStore.clearAttributeFilters()">
                清空
              </n-button>
            </div>
          </template>

          <div class="space-y-3 pb-1">
            <div class="space-y-1">
              <div class="text-xs text-gray-500 dark:text-neutral-400">文件名</div>
              <n-input
                v-model:value="galleryStore.filename"
                size="small"
                placeholder="匹配文件名或标题..."
                clearable
                @keydown.enter.exact.prevent="handleImmediateSearch"
              />
            </div>

            <div class="space-y-1">
              <div class="text-xs text-gray-500 dark:text-neutral-400">文件大小</div>
              <n-select
                v-model:value="galleryStore.sizePreset"
                :options="FILE_SIZE_OPTIONS"
                placeholder="全部大小"
                clearable
                size="small"
              />
            </div>

            <div class="space-y-1">
              <div class="text-xs text-gray-500 dark:text-neutral-400">分辨率</div>
              <n-select
                v-model:value="galleryStore.resolutionPreset"
                :options="RESOLUTION_OPTIONS"
                placeholder="全部分辨率"
                clearable
                size="small"
              />
            </div>

            <div class="space-y-1.5">
              <div class="text-xs text-gray-500 dark:text-neutral-400">画面方向</div>
              <n-checkbox-group v-model:value="galleryStore.orientations">
                <div class="grid grid-cols-3 gap-1">
                  <n-checkbox value="LANDSCAPE" label="横图" />
                  <n-checkbox value="PORTRAIT" label="竖图" />
                  <n-checkbox value="SQUARE" label="方图" />
                </div>
              </n-checkbox-group>
            </div>

            <div class="space-y-1">
              <div class="text-xs text-gray-500 dark:text-neutral-400">图片状态</div>
              <n-select
                v-model:value="galleryStore.status"
                :options="statusOptions"
                placeholder="全部状态"
                clearable
                size="small"
              />
            </div>
          </div>
        </n-collapse-item>

        <!-- ③ 标签（位于最下方，新增标签不影响上方控件） -->
        <n-collapse-item title="标签" name="tags">
          <template #header-extra>
            <div v-if="galleryStore.tags.length > 0" class="flex items-center gap-1.5" @click.stop>
              <span class="px-1.5 py-0.5 rounded-full bg-emerald-500/15 text-emerald-600 dark:text-emerald-400 text-[11px] tabular-nums leading-none">
                {{ galleryStore.tags.length }}
              </span>
              <n-button size="tiny" quaternary @click="galleryStore.clearTags()">
                清空
              </n-button>
            </div>
          </template>

          <div class="space-y-2.5 pb-2">
            <TagSearchInput
              @add="(raw) => galleryStore.addTagsFromInput(raw)"
              @submit="handleImmediateSearch"
            />

            <div v-if="galleryStore.tags.length" class="flex flex-wrap gap-1.5">
              <n-tooltip v-for="token in galleryStore.tags" :key="token" trigger="hover" placement="top">
                <template #trigger>
                  <n-tag
                    size="small"
                    round
                    closable
                    :bordered="false"
                    :type="token.startsWith('-') ? 'error' : 'success'"
                    class="cursor-pointer select-none max-w-full !h-auto py-0.5"
                    @click="galleryStore.toggleTagExclude(token)"
                    @close="galleryStore.removeTag(token)"
                  >
                    <span class="truncate block max-w-[195px] leading-[1.4]">{{ token }}</span>
                  </n-tag>
                </template>
                {{ token.startsWith('-') ? '排除该标签（点击切换为包含）' : '包含该标签（点击切换为排除）' }}
              </n-tooltip>
            </div>
          </div>
        </n-collapse-item>
      </n-collapse>
    </div>

    <!-- 底部固定操作栏：搜索与重置常驻底部（筛选变动也会自动触发） -->
    <div class="p-3 border-t border-gray-200 dark:border-neutral-800 shrink-0 flex gap-2">
      <n-button type="primary" size="small" class="flex-1" @click="handleImmediateSearch">
        <template #icon><n-icon><Search24Regular /></n-icon></template>
        搜索
      </n-button>
      <n-button secondary size="small" class="flex-1" @click="handleReset">
        <template #icon><n-icon><Dismiss24Regular /></n-icon></template>
        重置
      </n-button>
    </div>
  </div>
</template>
