<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import {
  NAutoComplete,
  NButton,
  NIcon,
  NInput,
  NModal,
  NPopconfirm,
  NSpin,
  NTag,
  type AutoCompleteOption,
  useMessage,
} from 'naive-ui'
import {
  ArrowDownload24Regular as DownloadIcon,
  ChevronLeft24Regular as PrevIcon,
  ChevronRight24Regular as NextIcon,
  Delete24Regular as DeleteIcon,
  Edit24Regular as EditIcon,
  ImageSearch24Regular as SimilarIcon,
  Sparkle24Regular as VectorIcon,
  Tag24Regular as TagIcon,
} from '@vicons/fluent'
import { imagesApi, type ImageDto } from '../../api/images'
import { analysisApi } from '../../api/analysis'
import { tagsApi } from '../../api/settings'
import { extractErrorMessage } from '../../api/client'

const props = defineProps<{
  show: boolean
  image: ImageDto | null
  loading: boolean
  hasPrev: boolean
  hasNext: boolean
}>()

const emit = defineEmits<{
  (e: 'update:show', value: boolean): void
  (e: 'updated', image: ImageDto): void
  (e: 'deleted', id: number): void
  (e: 'find-similar', image: ImageDto): void
  (e: 'prev'): void
  (e: 'next'): void
}>()

const message = useMessage()
const editingTitle = ref(false)
const titleDraft = ref('')
const newTagInput = ref('')
const tagOptions = ref<AutoCompleteOption[]>([])
const busy = ref(false)

watch(
  () => props.image,
  (img) => {
    editingTitle.value = false
    titleDraft.value = img?.title ?? ''
  },
  { immediate: true }
)

const formattedSize = computed(() => {
  const s = props.image?.size ?? 0
  if (s < 1024) return `${s} B`
  if (s < 1024 * 1024) return `${(s / 1024).toFixed(1)} KB`
  return `${(s / 1024 / 1024).toFixed(2)} MB`
})

let tagTimer: ReturnType<typeof setTimeout> | null = null
function onTagInput(val: string) {
  newTagInput.value = val
  if (tagTimer) clearTimeout(tagTimer)
  if (!val.trim()) {
    tagOptions.value = []
    return
  }
  tagTimer = setTimeout(async () => {
    try {
      const list = await tagsApi.search(val.trim(), 10)
      tagOptions.value = list.map((t) => ({ label: `${t.name} (${t.type})`, value: t.name }))
    } catch {
      tagOptions.value = []
    }
  }, 150)
}

async function saveTitle() {
  if (!props.image || !titleDraft.value.trim()) return
  try {
    const updated = await imagesApi.updateTitle(props.image.id, titleDraft.value.trim())
    emit('updated', updated)
    editingTitle.value = false
    message.success('标题已更新')
  } catch (err) {
    message.error(extractErrorMessage(err, '更新标题失败'))
  }
}

async function addTag() {
  if (!props.image || !newTagInput.value.trim()) return
  busy.value = true
  try {
    const updated = await imagesApi.addTag(props.image.id, { name: newTagInput.value.trim() })
    emit('updated', updated)
    newTagInput.value = ''
    tagOptions.value = []
  } catch (err) {
    message.error(extractErrorMessage(err, '添加标签失败'))
  } finally {
    busy.value = false
  }
}

async function removeTag(tagId: number) {
  if (!props.image) return
  try {
    const updated = await imagesApi.removeTag(props.image.id, tagId)
    emit('updated', updated)
  } catch (err) {
    message.error(extractErrorMessage(err, '移除标签失败'))
  }
}

async function triggerAnalysis(kind: 'tags' | 'vectors') {
  if (!props.image) return
  try {
    if (kind === 'tags') await analysisApi.enqueueTags(props.image.id)
    else await analysisApi.enqueueVectors(props.image.id)
    message.success(kind === 'tags' ? '已加入自动标签队列' : '已加入语义索引队列')
  } catch (err) {
    message.error(extractErrorMessage(err, '提交分析任务失败'))
  }
}

async function handleDelete() {
  if (!props.image) return
  try {
    await imagesApi.delete(props.image.id)
    message.success('已删除')
    emit('deleted', props.image.id)
    emit('update:show', false)
  } catch (err) {
    message.error(extractErrorMessage(err, '删除失败'))
  }
}

function handleDownload() {
  if (!props.image) return
  const a = document.createElement('a')
  a.href = props.image.imageUrl
  a.download = props.image.fileName || `${props.image.title}.${props.image.extension}`
  document.body.appendChild(a)
  a.click()
  document.body.removeChild(a)
}

function onKeydown(e: KeyboardEvent) {
  if (!props.show) return
  const tag = (e.target as HTMLElement)?.tagName
  if (tag === 'INPUT' || tag === 'TEXTAREA') return
  if (e.key === 'ArrowLeft' && props.hasPrev) emit('prev')
  else if (e.key === 'ArrowRight' && props.hasNext) emit('next')
  else if (e.key === 'Escape') emit('update:show', false)
}

onMounted(() => window.addEventListener('keydown', onKeydown))
onUnmounted(() => window.removeEventListener('keydown', onKeydown))
</script>

<template>
  <n-modal
    :show="show"
    preset="card"
    :bordered="false"
    style="width: 1080px; max-width: 95vw; max-height: 92vh"
    content-style="padding: 0; overflow: hidden;"
    @update:show="(v) => emit('update:show', v)"
  >
    <n-spin :show="loading">
      <div v-if="image" class="flex h-[78vh] flex-col md:flex-row">
        <!-- Left image canvas -->
        <div class="relative flex flex-1 items-center justify-center bg-zinc-950 p-4">
          <img
            :src="image.imageUrl"
            :alt="image.title"
            class="max-h-full max-w-full rounded object-contain select-none"
          />
          <n-button
            v-if="hasPrev"
            circle
            size="medium"
            class="!absolute left-3 top-1/2 -translate-y-1/2 bg-black/50 text-white"
            @click="emit('prev')"
          >
            <template #icon><n-icon><PrevIcon /></n-icon></template>
          </n-button>
          <n-button
            v-if="hasNext"
            circle
            size="medium"
            class="!absolute right-3 top-1/2 -translate-y-1/2 bg-black/50 text-white"
            @click="emit('next')"
          >
            <template #icon><n-icon><NextIcon /></n-icon></template>
          </n-button>
        </div>

        <!-- Right sidebar -->
        <div class="flex w-full shrink-0 flex-col border-t border-slate-200 bg-white dark:border-zinc-800 dark:bg-zinc-900 md:w-80 md:border-l md:border-t-0">
          <div class="flex-1 space-y-4 overflow-y-auto p-4">
            <!-- Title -->
            <div>
              <div v-if="!editingTitle" class="flex items-start justify-between gap-2">
                <h3 class="break-all text-base font-semibold leading-snug">{{ image.title }}</h3>
                <n-button text size="tiny" @click="editingTitle = true">
                  <template #icon><n-icon><EditIcon /></n-icon></template>
                </n-button>
              </div>
              <div v-else class="flex gap-1.5">
                <n-input v-model:value="titleDraft" size="small" @keydown.enter="saveTitle" />
                <n-button size="small" type="primary" @click="saveTitle">保存</n-button>
              </div>
              <div class="mt-1 text-xs text-slate-400">
                {{ image.width }} × {{ image.height }} · {{ formattedSize }} · {{ image.extension.toUpperCase() }} · 查看 {{ image.viewCount }}
              </div>
            </div>

            <!-- Primary CTA: Find similar -->
            <n-button
              type="primary"
              block
              secondary
              @click="emit('find-similar', image); emit('update:show', false)"
            >
              <template #icon><n-icon><SimilarIcon /></n-icon></template>
              查找相似图片
            </n-button>

            <!-- Indexed models -->
            <div class="space-y-1.5">
              <div class="text-xs font-medium text-slate-500">语义向量索引</div>
              <div class="flex flex-wrap gap-1.5">
                <n-tag v-for="m in image.indexedModelIds" :key="m" size="small" type="success" :bordered="false">
                  {{ m }}
                </n-tag>
                <span v-if="image.indexedModelIds.length === 0" class="text-xs text-slate-400">尚未建立索引</span>
              </div>
              <div v-if="image.analysisError" class="rounded bg-amber-50 p-2 text-xs text-amber-700 dark:bg-amber-950/40 dark:text-amber-300">
                {{ image.analysisError }}
              </div>
            </div>

            <!-- Tags -->
            <div class="space-y-2">
              <div class="text-xs font-medium text-slate-500">标签 ({{ image.tags.length }})</div>
              <div class="flex gap-1.5">
                <n-auto-complete
                  :value="newTagInput"
                  :options="tagOptions"
                  size="small"
                  placeholder="输入标签回车添加..."
                  @update:value="onTagInput"
                  @keydown.enter.prevent="addTag"
                />
                <n-button size="small" :loading="busy" @click="addTag">添加</n-button>
              </div>
              <div class="flex flex-wrap gap-1.5">
                <n-tag
                  v-for="tag in image.tags"
                  :key="tag.id"
                  size="small"
                  closable
                  :type="tag.sourceType === 'MANUAL' ? 'primary' : 'default'"
                  @close="removeTag(tag.id)"
                >
                  {{ tag.name }}
                </n-tag>
              </div>
            </div>
          </div>

          <!-- Footer actions -->
          <div class="flex flex-wrap items-center justify-between gap-1.5 border-t border-slate-200 p-3 dark:border-zinc-800">
            <div class="flex gap-1">
              <n-button size="tiny" secondary @click="triggerAnalysis('vectors')">
                <template #icon><n-icon><VectorIcon /></n-icon></template>
                重算向量
              </n-button>
              <n-button size="tiny" secondary @click="triggerAnalysis('tags')">
                <template #icon><n-icon><TagIcon /></n-icon></template>
                重算标签
              </n-button>
            </div>
            <div class="flex gap-1">
              <n-button size="tiny" secondary @click="handleDownload">
                <template #icon><n-icon><DownloadIcon /></n-icon></template>
                下载
              </n-button>
              <n-popconfirm @positive-click="handleDelete">
                <template #trigger>
                  <n-button size="tiny" type="error" secondary>
                    <template #icon><n-icon><DeleteIcon /></n-icon></template>
                  </n-button>
                </template>
                确定删除此图片及其本地文件？
              </n-popconfirm>
            </div>
          </div>
        </div>
      </div>
    </n-spin>
  </n-modal>
</template>
