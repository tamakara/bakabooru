<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import {
  NAutoComplete,
  NButton,
  NIcon,
  NInput,
  NInputGroup,
  NModal,
  NPopconfirm,
  NSkeleton,
  NSpin,
  NTag,
  NTooltip,
  type AutoCompleteOption,
  useMessage,
} from 'naive-ui'
import {
  AddOutline,
  CheckmarkOutline,
  ChevronBackOutline,
  ChevronForwardOutline,
  CloseOutline,
  CopyOutline,
  DownloadOutline,
  PencilOutline,
  RefreshOutline,
  SearchOutline,
  TrashOutline,
} from '@vicons/ionicons5'
import { imagesApi, type ImageDto, type ImageTagDto } from '../../api/images'
import { analysisApi } from '../../api/analysis'
import { tagsApi } from '../../api/settings'
import { extractErrorMessage } from '../../api/client'
import { useThemeStore } from '../../stores/theme'
import ImageLightbox from './ImageLightbox.vue'

const props = defineProps<{
  show: boolean
  image: ImageDto | null
  loading?: boolean
  hasPrev?: boolean
  hasNext?: boolean
}>()

const emit = defineEmits<{
  (e: 'update:show', value: boolean): void
  (e: 'update:image', value: ImageDto | null): void
  (e: 'updated', image: ImageDto): void
  (e: 'deleted', imageId: number): void
  (e: 'find-similar', image: ImageDto): void
  (e: 'search-tag', tagName: string): void
  (e: 'prev'): void
  (e: 'next'): void
}>()

const message = useMessage()
const themeStore = useThemeStore()
const editingName = ref(false)
const newName = ref('')
const isEditingTags = ref(false)
const newTagName = ref('')
const tagSearchOptions = ref<AutoCompleteOption[]>([])
const addingTag = ref(false)
const recomputingKind = ref<'tags' | 'vectors' | null>(null)
const showPreview = ref(false)

const tagTypeOrder = ['copyright', 'character', 'artist', 'general', 'meta', 'quality', 'rating', 'year']
const tagTypeMap: Record<string, string> = {
  copyright: '版权',
  character: '角色',
  artist: '作者',
  general: '一般',
  meta: '元数据',
  quality: '质量',
  rating: '分级',
  year: '年份',
}

const modelDisplayMap: Record<string, string> = {
  'siglip2-base-patch16-224': 'SigLIP 2 Base',
  'cl-tagger-v2': 'CL Tagger v2',
}

watch(
  () => props.image,
  (img) => {
    editingName.value = false
    newName.value = img?.title ?? ''
  },
  { immediate: true }
)

const formattedSize = computed(() => {
  const size = props.image?.size ?? 0
  if (size < 1024) return `${size} B`
  if (size < 1024 * 1024) return `${(size / 1024).toFixed(2)} KB`
  return `${(size / 1024 / 1024).toFixed(2)} MB`
})

const formattedCreatedAt = computed(() => {
  if (!props.image?.createdAt) return '-'
  const d = new Date(props.image.createdAt)
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
})

const formattedCreatedAtFull = computed(() => {
  if (!props.image?.createdAt) return '-'
  return new Date(props.image.createdAt).toLocaleString('zh-CN', { hour12: false })
})

const shortHash = computed(() => {
  const hash = props.image?.hash ?? ''
  if (hash.length <= 16) return hash || '-'
  return `${hash.slice(0, 10)}…${hash.slice(-6)}`
})

const aspectRatioText = computed(() => {
  const w = props.image?.width ?? 0
  const h = props.image?.height ?? 0
  if (!w || !h) return ''
  const mp = (w * h) / 1_000_000
  return mp >= 0.1 ? `${mp.toFixed(1)} MP` : ''
})

const groupedTags = computed(() => {
  const groups: Record<string, ImageTagDto[]> = {}
  tagTypeOrder.forEach((t) => (groups[t] = []))
  for (const tag of props.image?.tags ?? []) {
    const type = tag.type && groups[tag.type] ? tag.type : 'general'
    groups[type]!.push(tag)
  }
  return groups
})

function formatModelName(id: string) {
  return modelDisplayMap[id] || id
}

function getTagColor(type: string) {
  if (themeStore.isDark) {
    switch (type) {
      case 'copyright':
        return { color: 'rgba(213, 0, 249, 0.16)', textColor: '#e040fb' }
      case 'character':
        return { color: 'rgba(0, 200, 83, 0.16)', textColor: '#69f0ae' }
      case 'artist':
        return { color: 'rgba(255, 23, 68, 0.16)', textColor: '#ff5252' }
      case 'meta':
        return { color: 'rgba(255, 145, 0, 0.16)', textColor: '#ffab40' }
      case 'quality':
        return { color: 'rgba(0, 191, 165, 0.16)', textColor: '#1de9b6' }
      case 'rating':
        return { color: 'rgba(158, 158, 158, 0.16)', textColor: '#bdbdbd' }
      case 'year':
        return { color: 'rgba(124, 77, 255, 0.16)', textColor: '#b388ff' }
      default:
        return { color: 'rgba(59, 130, 246, 0.16)', textColor: '#93c5fd' }
    }
  }
  switch (type) {
    case 'copyright':
      return { color: 'rgba(168, 85, 247, 0.12)', textColor: '#7e22ce' }
    case 'character':
      return { color: 'rgba(16, 185, 129, 0.12)', textColor: '#047857' }
    case 'artist':
      return { color: 'rgba(239, 68, 68, 0.12)', textColor: '#b91c1c' }
    case 'meta':
      return { color: 'rgba(245, 158, 11, 0.14)', textColor: '#b45309' }
    case 'quality':
      return { color: 'rgba(20, 184, 166, 0.12)', textColor: '#0f766e' }
    case 'rating':
      return { color: 'rgba(107, 114, 128, 0.12)', textColor: '#374151' }
    case 'year':
      return { color: 'rgba(99, 102, 241, 0.12)', textColor: '#4338ca' }
    default:
      return { color: 'rgba(59, 130, 246, 0.12)', textColor: '#1d4ed8' }
  }
}

function cancelEditName() {
  editingName.value = false
  newName.value = props.image?.title ?? ''
}

async function saveTitle() {
  if (!props.image || !newName.value.trim()) return
  try {
    const updated = await imagesApi.updateTitle(props.image.id, newName.value.trim())
    emit('update:image', updated)
    emit('updated', updated)
    editingName.value = false
    message.success('标题已更新')
  } catch (err) {
    message.error(extractErrorMessage(err, '更新标题失败'))
  }
}

let tagTimer: ReturnType<typeof setTimeout> | null = null
function handleTagSearch(val: string | null) {
  if (tagTimer) clearTimeout(tagTimer)
  const text = (val ?? '').trim()
  if (!text) {
    tagSearchOptions.value = []
    return
  }
  tagTimer = setTimeout(async () => {
    try {
      const list = await tagsApi.search(text, 12)
      tagSearchOptions.value = list.map((t) => ({ label: t.name, value: t.name }))
    } catch {
      tagSearchOptions.value = []
    }
  }, 150)
}

async function handleAddTag() {
  if (!props.image || !newTagName.value.trim() || addingTag.value) return
  addingTag.value = true
  try {
    const updated = await imagesApi.addTag(props.image.id, { name: newTagName.value.trim() })
    emit('update:image', updated)
    emit('updated', updated)
    newTagName.value = ''
    tagSearchOptions.value = []
  } catch (err) {
    message.error(extractErrorMessage(err, '添加标签失败'))
  } finally {
    addingTag.value = false
  }
}

async function handleRemoveTag(tag: ImageTagDto) {
  if (!props.image) return
  try {
    const updated = await imagesApi.removeTag(props.image.id, tag.id)
    emit('update:image', updated)
    emit('updated', updated)
  } catch (err) {
    message.error(extractErrorMessage(err, '移除标签失败'))
  }
}

function handleTagClick(tag: ImageTagDto) {
  if (isEditingTags.value) return
  emit('search-tag', tag.name)
  emit('update:show', false)
}

async function copyText(text: string, label: string) {
  if (!text) return
  try {
    await navigator.clipboard.writeText(text)
    message.success(`已复制${label}`)
  } catch {
    const input = document.createElement('textarea')
    input.value = text
    input.style.position = 'fixed'
    input.style.opacity = '0'
    document.body.appendChild(input)
    input.select()
    document.execCommand('copy')
    document.body.removeChild(input)
    message.success(`已复制${label}`)
  }
}

async function handleRecompute(kind: 'tags' | 'vectors') {
  if (!props.image || recomputingKind.value) return
  recomputingKind.value = kind
  try {
    if (kind === 'tags') await analysisApi.enqueueTags(props.image.id)
    else await analysisApi.enqueueVectors(props.image.id)
    message.success(kind === 'tags' ? '标签重算任务已提交' : '向量重算任务已提交')
    const updated: ImageDto = { ...props.image, status: 'ANALYZING', analysisError: null }
    emit('update:image', updated)
    emit('updated', updated)
  } catch (err) {
    message.error(extractErrorMessage(err, '提交分析任务失败'))
  } finally {
    recomputingKind.value = null
  }
}

async function handleDelete() {
  if (!props.image) return
  const deletedId = props.image.id
  try {
    await imagesApi.delete(deletedId)
    message.success('删除成功')
    emit('update:show', false)
    emit('deleted', deletedId)
  } catch (err) {
    message.error(extractErrorMessage(err, '删除失败'))
  }
}

function handleDownload() {
  if (!props.image) return
  const link = document.createElement('a')
  link.href = props.image.imageUrl
  link.download = props.image.fileName || `${props.image.title}.${props.image.extension}`
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
}

function handleKeydown(e: KeyboardEvent) {
  if (!props.show || showPreview.value) return
  if (e.key === 'Escape' && editingName.value) {
    e.stopPropagation()
    cancelEditName()
    return
  }
  const tag = (e.target as HTMLElement)?.tagName
  if (tag === 'INPUT' || tag === 'TEXTAREA') return
  if (e.key === 'ArrowLeft' && props.hasPrev) emit('prev')
  else if (e.key === 'ArrowRight' && props.hasNext) emit('next')
  else if (e.key === 'Escape') emit('update:show', false)
}

onMounted(() => window.addEventListener('keydown', handleKeydown))
onUnmounted(() => window.removeEventListener('keydown', handleKeydown))
</script>

<template>
  <n-modal
    :show="show"
    @update:show="(v: boolean) => emit('update:show', v)"
    :auto-focus="false"
    :close-on-esc="!editingName && !showPreview"
    :mask-closable="false"
    style="margin: 0; padding: 0; max-width: 100vw; width: 100vw; height: 100dvh;"
  >
    <div class="w-screen h-[100dvh] box-border flex min-h-0 min-w-0 flex-col overflow-hidden bg-neutral-100 dark:bg-black text-gray-900 dark:text-neutral-100">
      <div class="flex-1 flex flex-col lg:flex-row w-full h-full lg:overflow-hidden overflow-y-auto relative">
        <!-- 主图预览区（点击进入全屏无级缩放/拖拽预览） -->
        <div class="flex-none w-full h-[58vh] lg:h-full lg:flex-1 lg:w-auto flex items-center justify-center bg-neutral-100 dark:bg-black overflow-hidden sticky top-0 lg:relative z-0">
          <n-spin v-if="loading" size="large" description="加载中..." />

          <img
            v-else-if="image"
            :src="image.imageUrl"
            :alt="image.title"
            class="max-h-full max-w-full object-contain cursor-zoom-in select-none"
            title="点击进入全屏预览（滚轮缩放 / 左键拖拽）"
            @click="showPreview = true"
          />

          <div
            v-if="hasPrev"
            class="absolute left-3 top-1/2 -translate-y-1/2 z-10 p-2 rounded-full bg-black/25 hover:bg-black/65 text-white/80 hover:text-white opacity-45 hover:opacity-100 backdrop-blur-sm cursor-pointer transition-all flex items-center justify-center"
            @click.stop="emit('prev')"
          >
            <n-icon size="26" :component="ChevronBackOutline" />
          </div>

          <div
            v-if="hasNext"
            class="absolute right-3 top-1/2 -translate-y-1/2 z-10 p-2 rounded-full bg-black/25 hover:bg-black/65 text-white/80 hover:text-white opacity-45 hover:opacity-100 backdrop-blur-sm cursor-pointer transition-all flex items-center justify-center"
            @click.stop="emit('next')"
          >
            <n-icon size="26" :component="ChevronForwardOutline" />
          </div>
        </div>

        <!-- 右侧信息面板（自适应全局浅色/深色主题） -->
        <div class="flex-none w-full lg:w-[400px] lg:h-full bg-white dark:bg-neutral-900 border-t lg:border-t-0 lg:border-l border-gray-200 dark:border-neutral-800 flex flex-col relative z-20 min-h-[40vh]">
          <!-- 顶部操作栏 -->
          <div v-if="loading" class="px-4 py-3 border-b border-gray-200 dark:border-neutral-800 shrink-0">
            <div class="grid grid-cols-4 gap-2">
              <n-skeleton height="28px" :sharp="false" />
              <n-skeleton height="28px" :sharp="false" />
              <n-skeleton height="28px" :sharp="false" />
              <n-skeleton height="28px" :sharp="false" />
            </div>
          </div>

          <div v-else-if="image" class="px-4 py-3 border-b border-gray-200 dark:border-neutral-800 shrink-0 grid grid-cols-4 gap-2">
            <n-button
              secondary
              type="primary"
              size="small"
              class="w-full"
              @click="emit('find-similar', image); emit('update:show', false)"
            >
              <template #icon><n-icon :component="SearchOutline" /></template>
              找相似
            </n-button>
            <n-button secondary type="info" size="small" class="w-full" @click="handleDownload">
              <template #icon><n-icon :component="DownloadOutline" /></template>
              下载
            </n-button>
            <n-popconfirm @positive-click="handleDelete" placement="bottom">
              <template #trigger>
                <n-button secondary type="error" size="small" class="w-full">
                  <template #icon><n-icon :component="TrashOutline" /></template>
                  删除
                </n-button>
              </template>
              确定要永久删除这张图片吗？
            </n-popconfirm>
            <n-button secondary size="small" class="w-full" @click="emit('update:show', false)">
              <template #icon><n-icon :component="CloseOutline" /></template>
              返回
            </n-button>
          </div>

          <!-- 加载骨架 -->
          <div v-if="loading" class="flex-1 p-4 space-y-4">
            <n-skeleton text :repeat="2" />
            <n-skeleton height="128px" :sharp="false" />
            <n-skeleton height="96px" :sharp="false" />
            <n-skeleton text :repeat="4" />
          </div>

          <!-- 详情内容 -->
          <div v-else-if="image" class="flex-1 overflow-y-auto p-4 space-y-4">
            <!-- 标题与摘要 -->
            <div class="space-y-1.5">
              <div v-if="!editingName" class="flex items-start justify-between gap-2">
                <h3 class="text-[15px] font-semibold text-gray-900 dark:text-white break-all m-0 leading-snug">{{ image.title }}</h3>
                <n-tooltip trigger="hover">
                  <template #trigger>
                    <n-button size="tiny" quaternary circle class="shrink-0 mt-0.5" @click="editingName = true">
                      <template #icon><n-icon :component="PencilOutline" /></template>
                    </n-button>
                  </template>
                  重命名
                </n-tooltip>
              </div>
              <div v-else class="flex items-center gap-1.5">
                <n-input
                  v-model:value="newName"
                  size="small"
                  autofocus
                  @keydown.enter="saveTitle"
                  @keydown.esc.stop="cancelEditName"
                />
                <n-button size="small" type="primary" @click="saveTitle">保存</n-button>
                <n-button size="small" quaternary @click="cancelEditName">取消</n-button>
              </div>

              <div class="flex items-center flex-wrap gap-1.5 text-xs text-gray-500 dark:text-neutral-400 tabular-nums">
                <span class="px-1.5 py-0.5 rounded bg-gray-100 dark:bg-neutral-800 text-gray-700 dark:text-neutral-200 font-medium text-[11px] leading-none">
                  {{ image.extension.toUpperCase() }}
                </span>
                <span>{{ image.width }} × {{ image.height }}</span>
                <span class="text-gray-300 dark:text-neutral-600">·</span>
                <span>{{ formattedSize }}</span>
                <template v-if="aspectRatioText">
                  <span class="text-gray-300 dark:text-neutral-600">·</span>
                  <span>{{ aspectRatioText }}</span>
                </template>
              </div>
            </div>

            <!-- 基本信息卡片 -->
            <section class="rounded-lg bg-gray-50/70 dark:bg-neutral-800/45 border border-gray-200 dark:border-neutral-800 overflow-hidden">
              <div class="grid grid-cols-2 gap-px bg-gray-200/80 dark:bg-neutral-800/70">
                <div class="bg-white dark:bg-neutral-900/75 px-3.5 py-2.5">
                  <div class="text-[11px] text-gray-500 dark:text-neutral-400 mb-0.5">分辨率</div>
                  <div class="text-[13px] font-medium text-gray-900 dark:text-neutral-100 tabular-nums">
                    {{ image.width }} × {{ image.height }}
                  </div>
                </div>
                <div class="bg-white dark:bg-neutral-900/75 px-3.5 py-2.5">
                  <div class="text-[11px] text-gray-500 dark:text-neutral-400 mb-0.5">文件大小</div>
                  <div class="text-[13px] font-medium text-gray-900 dark:text-neutral-100 tabular-nums">
                    {{ formattedSize }}
                  </div>
                </div>
                <div class="bg-white dark:bg-neutral-900/75 px-3.5 py-2.5">
                  <div class="text-[11px] text-gray-500 dark:text-neutral-400 mb-0.5">查看次数</div>
                  <div class="text-[13px] font-medium text-gray-900 dark:text-neutral-100 tabular-nums">
                    {{ image.viewCount }} 次
                  </div>
                </div>
                <div class="bg-white dark:bg-neutral-900/75 px-3.5 py-2.5 min-w-0">
                  <div class="text-[11px] text-gray-500 dark:text-neutral-400 mb-0.5">上传时间</div>
                  <n-tooltip trigger="hover" placement="top">
                    <template #trigger>
                      <div class="text-[13px] font-medium text-gray-900 dark:text-neutral-100 tabular-nums truncate">
                        {{ formattedCreatedAt }}
                      </div>
                    </template>
                    {{ formattedCreatedAtFull }}
                  </n-tooltip>
                </div>
              </div>

              <div class="border-t border-gray-200 dark:border-neutral-800/90 divide-y divide-gray-200/70 dark:divide-neutral-800/60">
                <div class="px-3.5 py-2 flex items-center justify-between gap-3">
                  <span class="text-xs text-gray-500 dark:text-neutral-400 shrink-0">文件名</span>
                  <div class="flex items-center gap-1 min-w-0">
                    <n-tooltip trigger="hover" placement="top">
                      <template #trigger>
                        <span class="text-xs text-gray-700 dark:text-neutral-200 font-mono truncate">{{ image.fileName }}</span>
                      </template>
                      {{ image.fileName }}
                    </n-tooltip>
                    <n-button
                      size="tiny"
                      quaternary
                      circle
                      class="shrink-0"
                      aria-label="复制文件名"
                      @click="copyText(image.fileName, '文件名')"
                    >
                      <template #icon><n-icon :size="13" :component="CopyOutline" /></template>
                    </n-button>
                  </div>
                </div>

                <div class="px-3.5 py-2 flex items-center justify-between gap-3">
                  <span class="text-xs text-gray-500 dark:text-neutral-400 shrink-0">SHA-256</span>
                  <div class="flex items-center gap-1 min-w-0">
                    <n-tooltip trigger="hover" placement="top">
                      <template #trigger>
                        <span class="text-xs text-gray-600 dark:text-neutral-300 font-mono tabular-nums">{{ shortHash }}</span>
                      </template>
                      {{ image.hash }}
                    </n-tooltip>
                    <n-button
                      size="tiny"
                      quaternary
                      circle
                      class="shrink-0"
                      aria-label="复制 SHA-256"
                      @click="copyText(image.hash, 'SHA-256')"
                    >
                      <template #icon><n-icon :size="13" :component="CopyOutline" /></template>
                    </n-button>
                  </div>
                </div>
              </div>
            </section>

            <!-- AI 分析状态卡片 -->
            <section class="rounded-lg bg-gray-50/70 dark:bg-neutral-800/45 border border-gray-200 dark:border-neutral-800 px-3.5 py-3 space-y-2.5">
              <div class="text-xs font-semibold text-gray-700 dark:text-neutral-300">AI 分析</div>

              <div class="flex items-center justify-between gap-2">
                <span class="text-xs text-gray-500 dark:text-neutral-400 shrink-0">语义向量</span>
                <div class="flex items-center gap-1.5 min-w-0 justify-end">
                  <div class="flex flex-wrap justify-end gap-1">
                    <n-tag
                      v-for="modelId in image.indexedModelIds"
                      :key="modelId"
                      size="small"
                      :bordered="false"
                      type="success"
                    >
                      {{ formatModelName(modelId) }}
                    </n-tag>
                    <n-tag v-if="!image.indexedModelIds.length" size="small" :bordered="false">
                      未建立
                    </n-tag>
                  </div>
                  <n-button
                    size="tiny"
                    quaternary
                    :loading="recomputingKind === 'vectors'"
                    :disabled="recomputingKind !== null && recomputingKind !== 'vectors'"
                    @click="handleRecompute('vectors')"
                  >
                    <template #icon><n-icon :component="RefreshOutline" /></template>
                    重算
                  </n-button>
                </div>
              </div>

              <div class="flex items-center justify-between gap-2 pt-2 border-t border-gray-200/80 dark:border-neutral-800/70">
                <span class="text-xs text-gray-500 dark:text-neutral-400 shrink-0">自动标签</span>
                <div class="flex items-center gap-1.5">
                  <span class="text-xs text-gray-700 dark:text-neutral-200 tabular-nums">
                    {{ image.tags.length ? `已识别 ${image.tags.length} 个` : '暂无标签' }}
                  </span>
                  <n-button
                    size="tiny"
                    quaternary
                    :loading="recomputingKind === 'tags'"
                    :disabled="recomputingKind !== null && recomputingKind !== 'tags'"
                    @click="handleRecompute('tags')"
                  >
                    <template #icon><n-icon :component="RefreshOutline" /></template>
                    重算
                  </n-button>
                </div>
              </div>

              <div
                v-if="image.analysisError"
                class="text-xs text-amber-700 dark:text-amber-300 bg-amber-50 dark:bg-amber-950/50 border border-amber-200 dark:border-amber-800/40 px-2.5 py-2 rounded"
              >
                {{ image.analysisError }}
              </div>
            </section>

            <!-- 标签部分（保留原版彩色分组，点击标签可直接筛选） -->
            <section class="rounded-lg bg-gray-50/70 dark:bg-neutral-800/45 border border-gray-200 dark:border-neutral-800 px-3.5 py-3 space-y-3">
              <div class="flex items-center justify-between gap-2">
                <div class="flex items-center gap-2">
                  <span class="text-xs font-semibold text-gray-700 dark:text-neutral-300">标签</span>
                  <span class="px-1.5 py-0.5 rounded-full bg-gray-200/70 dark:bg-neutral-800 text-[11px] text-gray-600 dark:text-neutral-400 tabular-nums leading-none">
                    {{ image.tags.length }}
                  </span>
                </div>
                <n-button
                  size="tiny"
                  secondary
                  :type="isEditingTags ? 'warning' : 'default'"
                  @click="isEditingTags = !isEditingTags"
                >
                  <template #icon>
                    <n-icon :component="isEditingTags ? CheckmarkOutline : PencilOutline" />
                  </template>
                  {{ isEditingTags ? '完成' : '编辑' }}
                </n-button>
              </div>

              <div v-if="isEditingTags">
                <n-input-group>
                  <n-auto-complete
                    v-model:value="newTagName"
                    :options="tagSearchOptions"
                    placeholder="输入或新建标签..."
                    size="small"
                    clearable
                    class="flex-1"
                    @update:value="handleTagSearch"
                    @keydown.enter.prevent="handleAddTag"
                  />
                  <n-button size="small" type="primary" secondary :loading="addingTag" @click="handleAddTag">
                    <template #icon><n-icon :component="AddOutline" /></template>
                  </n-button>
                </n-input-group>
              </div>

              <div v-if="image.tags.length" class="space-y-3">
                <template v-for="type in tagTypeOrder" :key="type">
                  <div v-if="groupedTags[type]?.length" class="space-y-1.5">
                    <div class="flex items-center gap-1.5 text-[11px] text-gray-500 dark:text-neutral-400">
                      <span class="font-medium">{{ tagTypeMap[type] || type }}</span>
                      <span class="text-gray-400 dark:text-neutral-600 tabular-nums">{{ groupedTags[type]!.length }}</span>
                    </div>
                    <div class="flex flex-wrap gap-1.5">
                      <n-tag
                        v-for="tag in groupedTags[type]"
                        :key="tag.id"
                        size="small"
                        round
                        :bordered="false"
                        :color="getTagColor(type)"
                        :closable="isEditingTags"
                        :class="isEditingTags ? '' : 'cursor-pointer hover:brightness-95 dark:hover:brightness-125 transition-all'"
                        :title="isEditingTags ? undefined : `点击按标签 ${tag.name} 筛选`"
                        @click="handleTagClick(tag)"
                        @close="handleRemoveTag(tag)"
                      >
                        {{ tag.name }}
                      </n-tag>
                    </div>
                  </div>
                </template>
              </div>
              <div v-else class="text-xs text-gray-400 dark:text-neutral-500 py-1">
                暂无标签，可点击右上角「编辑」手动添加，或在「AI 分析」中点击重算
              </div>
            </section>
          </div>
        </div>
      </div>
    </div>
  </n-modal>

  <ImageLightbox
    v-if="image"
    v-model:show="showPreview"
    :src="image.imageUrl"
    :alt="image.title"
    :has-prev="hasPrev"
    :has-next="hasNext"
    @prev="emit('prev')"
    @next="emit('next')"
  />
</template>
