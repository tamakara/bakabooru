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
  useMessage,
} from 'naive-ui'
import { Archive24Regular, Dismiss24Regular, Search24Regular } from '@vicons/fluent'
import { FILE_SIZE_OPTIONS, RESOLUTION_OPTIONS, useGalleryStore } from '../../stores/gallery'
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
  <div class="flex flex-col h-full min-h-0 overflow-hidden">
    <!-- 可滚动主体：1. 排序方式 → 2. 内容检索 → 3. 属性筛选 → 4. 标签筛选（均支持展开/折叠） -->
    <div class="flex-1 min-h-0 overflow-y-auto px-3.5 py-2">
      <n-collapse v-model:expanded-names="galleryStore.expandedSections" display-directive="show">
        <!-- ① 排序方式 -->
        <n-collapse-item title="排序方式" name="sort">
          <div class="grid grid-cols-2 gap-2 pb-1">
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
        </n-collapse-item>

        <!-- ② 文本 / 以图搜图（分段按钮 + v-show 零延迟瞬切，避免 Tab 动画卡顿） -->
        <n-collapse-item title="内容检索" name="search">
          <div class="space-y-2.5 pb-1">
            <n-radio-group
              v-model:value="galleryStore.searchTab"
              size="small"
              class="radio-group-full"
            >
              <n-radio-button value="TEXT">文本检索</n-radio-button>
              <n-radio-button value="IMAGE">以图搜图</n-radio-button>
            </n-radio-group>

            <div v-show="galleryStore.searchTab === 'TEXT'">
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
          </div>
        </n-collapse-item>

        <!-- ③ 属性筛选（文件大小、分辨率、画面方向、图片状态） -->
        <n-collapse-item title="属性筛选" name="filters">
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

        <!-- ④ 标签筛选（位于最下方，新增标签不影响上方控件） -->
        <n-collapse-item title="标签筛选" name="tags">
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
              @submit="handleSubmit"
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
                    class="cursor-pointer select-none max-w-full"
                    @click="galleryStore.toggleTagExclude(token)"
                    @close="galleryStore.removeTag(token)"
                  >
                    <span class="truncate block max-w-[195px]">{{ token }}</span>
                  </n-tag>
                </template>
                {{ token.startsWith('-') ? '排除该标签（点击切换为包含）' : '包含该标签（点击切换为排除）' }}
              </n-tooltip>
            </div>

            <div v-else class="text-[11px] text-gray-400 dark:text-neutral-500 leading-relaxed">
              输入标签后按回车或点击 + 加入列表，支持 -排除
            </div>
          </div>
        </n-collapse-item>
      </n-collapse>
    </div>

    <!-- 底部固定操作栏：始终锚定在侧栏底部，不受上方内容滚动影响 -->
    <div class="p-3 border-t border-gray-200 dark:border-neutral-800 shrink-0 flex gap-2">
      <n-button type="primary" size="small" class="flex-1" @click="handleSubmit">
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
