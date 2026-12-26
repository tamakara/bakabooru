<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import {
  darkTheme,
  NAutoComplete,
  NButton,
  NConfigProvider,
  NDivider,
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
  ChevronBackOutline,
  ChevronForwardOutline,
  CloseOutline,
  DocumentTextOutline,
  DownloadOutline,
  EyeOutline,
  HardwareChipOutline,
  ImageOutline,
  PencilOutline,
  PricetagOutline,
  RefreshOutline,
  ResizeOutline,
  SearchOutline,
  TimeOutline,
  TrashOutline,
} from '@vicons/ionicons5'
import { imagesApi, type ImageDto, type ImageTagDto } from '../../api/images'
import { analysisApi } from '../../api/analysis'
import { tagsApi } from '../../api/settings'
import { extractErrorMessage } from '../../api/client'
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
  (e: 'refresh'): void
  (e: 'find-similar', image: ImageDto): void
  (e: 'search-tag', tagName: string): void
  (e: 'prev'): void
  (e: 'next'): void
}>()

const message = useMessage()
const editingName = ref(false)
const newName = ref('')
const isEditingTags = ref(false)
const newTagName = ref('')
const tagSearchOptions = ref<AutoCompleteOption[]>([])
const addingTag = ref(false)
const recomputing = ref(false)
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
  return new Date(props.image.createdAt).toLocaleString('zh-CN', { hour12: false })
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

function cancelEditName() {
  editingName.value = false
  newName.value = props.image?.title ?? ''
}

async function saveTitle() {
  if (!props.image || !newName.value.trim()) return
  try {
    const updated = await imagesApi.updateTitle(props.image.id, newName.value.trim())
    emit('update:image', updated)
    emit('refresh')
    editingName.value = false
    message.success('标题已更新')
  } catch (err) {
    message.error(extractErrorMessage(err, '更新标题失败'))
  }
}

let tagTimer: ReturnType<typeof setTimeout> | null = null
function handleTagSearch(val: string) {
  if (tagTimer) clearTimeout(tagTimer)
  if (!val.trim()) {
    tagSearchOptions.value = []
    return
  }
  tagTimer = setTimeout(async () => {
    try {
      const list = await tagsApi.search(val.trim(), 12)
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
    emit('refresh')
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
    emit('refresh')
  } catch (err) {
    message.error(extractErrorMessage(err, '移除标签失败'))
  }
}

function handleTagClick(tag: ImageTagDto) {
  if (isEditingTags.value) return
  emit('search-tag', tag.name)
  emit('update:show', false)
}

async function handleRecompute(kind: 'tags' | 'vectors') {
  if (!props.image || recomputing.value) return
  recomputing.value = true
  try {
    if (kind === 'tags') await analysisApi.enqueueTags(props.image.id)
    else await analysisApi.enqueueVectors(props.image.id)
    message.success(kind === 'tags' ? '标签重算任务已提交' : '向量重算任务已提交')
    emit('refresh')
  } catch (err) {
    message.error(extractErrorMessage(err, '提交分析任务失败'))
  } finally {
    recomputing.value = false
  }
}

async function handleDelete() {
  if (!props.image) return
  try {
    await imagesApi.delete(props.image.id)
    message.success('删除成功')
    emit('update:show', false)
    emit('refresh')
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
    <!-- Force dark Naive UI tokens inside the dark cinema lightbox so inputs/buttons always have crisp contrast -->
    <n-config-provider :theme="darkTheme">
      <div class="w-screen h-[100dvh] box-border flex min-h-0 min-w-0 flex-col overflow-hidden bg-black text-white">
        <div class="flex-1 flex flex-col lg:flex-row w-full h-full lg:overflow-hidden overflow-y-auto relative">
          <!-- 主图预览区（点击进入全屏无级缩放/拖拽预览） -->
          <div class="flex-none w-full h-[58vh] lg:h-full lg:flex-1 lg:w-auto flex items-center justify-center bg-black overflow-hidden sticky top-0 lg:relative z-0">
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
              class="absolute left-4 top-1/2 -translate-y-1/2 z-10 p-2 rounded-full bg-black/55 hover:bg-black/85 text-white cursor-pointer transition-all flex items-center justify-center"
              @click.stop="emit('prev')"
            >
              <n-icon size="28" :component="ChevronBackOutline" />
            </div>

            <div
              v-if="hasNext"
              class="absolute right-4 top-1/2 -translate-y-1/2 z-10 p-2 rounded-full bg-black/55 hover:bg-black/85 text-white cursor-pointer transition-all flex items-center justify-center"
              @click.stop="emit('next')"
            >
              <n-icon size="28" :component="ChevronForwardOutline" />
            </div>
          </div>

          <!-- 右侧暗色信息面板 -->
          <div class="flex-none w-full lg:w-[390px] lg:h-full bg-neutral-900 border-t lg:border-t-0 lg:border-l border-neutral-800 flex flex-col relative z-20 min-h-[40vh]">
            <!-- 顶部操作栏 -->
            <div v-if="loading" class="p-4 border-b border-neutral-800 shrink-0">
              <div class="grid grid-cols-3 gap-2">
                <n-skeleton height="34px" :sharp="false" />
                <n-skeleton height="34px" :sharp="false" />
                <n-skeleton height="34px" :sharp="false" />
              </div>
            </div>

            <div v-else-if="image" class="p-3.5 border-b border-neutral-800 shrink-0 flex items-center gap-2">
              <n-button
                secondary
                type="primary"
                size="small"
                class="flex-1"
                @click="emit('find-similar', image); emit('update:show', false)"
              >
                <template #icon><n-icon :component="SearchOutline" /></template>
                找相似
              </n-button>
              <n-button secondary type="info" size="small" class="flex-1" @click="handleDownload">
                <template #icon><n-icon :component="DownloadOutline" /></template>
                下载
              </n-button>
              <n-popconfirm @positive-click="handleDelete" placement="bottom">
                <template #trigger>
                  <n-button secondary type="error" size="small" aria-label="删除图片">
                    <template #icon><n-icon :component="TrashOutline" /></template>
                  </n-button>
                </template>
                确定要永久删除这张图片吗？
              </n-popconfirm>
              <n-button quaternary circle size="small" aria-label="关闭详情" @click="emit('update:show', false)">
                <template #icon><n-icon :component="CloseOutline" /></template>
              </n-button>
            </div>

            <!-- 详情内容 -->
            <div v-if="image && !loading" class="flex-1 overflow-y-auto p-4 space-y-5">
              <!-- 标题 -->
              <div>
                <div v-if="!editingName" class="flex items-start justify-between gap-2">
                  <h3 class="text-base font-semibold text-white break-all m-0 leading-snug">{{ image.title }}</h3>
                  <n-tooltip trigger="hover">
                    <template #trigger>
                      <n-button size="tiny" quaternary circle @click="editingName = true">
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
              </div>

              <!-- 基础属性 -->
              <div class="grid grid-cols-2 gap-x-3 gap-y-2.5 text-xs text-gray-300">
                <div class="flex items-center gap-1.5 min-w-0">
                  <n-icon class="text-gray-500 shrink-0" :component="ResizeOutline" />
                  <span class="tabular-nums">{{ image.width }} × {{ image.height }}</span>
                </div>
                <div class="flex items-center gap-1.5 min-w-0">
                  <n-icon class="text-gray-500 shrink-0" :component="ImageOutline" />
                  <span class="tabular-nums">{{ formattedSize }} · {{ image.extension.toUpperCase() }}</span>
                </div>
                <div class="flex items-center gap-1.5 min-w-0">
                  <n-icon class="text-gray-500 shrink-0" :component="EyeOutline" />
                  <span class="tabular-nums">查看 {{ image.viewCount }} 次</span>
                </div>
                <div class="flex items-center gap-1.5 min-w-0">
                  <n-icon class="text-gray-500 shrink-0" :component="TimeOutline" />
                  <span class="truncate tabular-nums">{{ formattedCreatedAt }}</span>
                </div>
              </div>

              <!-- 语义向量索引 -->
              <div class="space-y-2">
                <div class="flex items-center justify-between">
                  <span class="text-xs text-gray-400 font-semibold uppercase tracking-wider flex items-center gap-1.5">
                    <n-icon :component="HardwareChipOutline" /> 语义索引
                  </span>
                  <n-tooltip trigger="hover">
                    <template #trigger>
                      <n-button size="tiny" secondary circle :loading="recomputing" @click="handleRecompute('vectors')">
                        <template #icon><n-icon :component="RefreshOutline" /></template>
                      </n-button>
                    </template>
                    重新计算语义向量
                  </n-tooltip>
                </div>
                <div class="flex flex-wrap gap-1.5">
                  <n-tag
                    v-for="modelId in image.indexedModelIds"
                    :key="modelId"
                    size="small"
                    :bordered="false"
                    type="success"
                  >
                    {{ formatModelName(modelId) }}
                  </n-tag>
                  <span v-if="!image.indexedModelIds.length" class="text-xs text-gray-500 italic">尚未建立向量索引</span>
                </div>
                <div v-if="image.analysisError" class="text-xs text-amber-400 bg-amber-950/40 p-2 rounded">
                  {{ image.analysisError }}
                </div>
              </div>

              <!-- 文件名与哈希 -->
              <div class="space-y-2.5">
                <div class="flex flex-col gap-1">
                  <span class="text-gray-500 text-xs flex items-center gap-1">
                    <n-icon :component="DocumentTextOutline" /> 文件名
                  </span>
                  <n-tooltip trigger="hover" placement="top">
                    <template #trigger>
                      <span class="text-gray-300 text-xs truncate font-mono bg-black/35 px-2.5 py-1.5 rounded border border-neutral-800 select-all block">
                        {{ image.fileName }}
                      </span>
                    </template>
                    {{ image.fileName }}
                  </n-tooltip>
                </div>
                <div class="flex flex-col gap-1">
                  <span class="text-gray-500 text-xs"># SHA-256</span>
                  <n-tooltip trigger="hover" placement="top">
                    <template #trigger>
                      <span class="text-gray-300 text-xs truncate font-mono bg-black/35 px-2.5 py-1.5 rounded border border-neutral-800 select-all block">
                        {{ image.hash }}
                      </span>
                    </template>
                    {{ image.hash }}
                  </n-tooltip>
                </div>
              </div>

              <n-divider class="!my-0" />

              <!-- 标签部分（保留原版彩色分组，点击标签可直接筛选） -->
              <div class="flex flex-col gap-3">
                <div class="flex items-center justify-between">
                  <div class="text-xs text-gray-400 uppercase font-semibold tracking-wider flex items-center gap-1.5">
                    <n-icon :component="PricetagOutline" />
                    标签 ({{ image.tags.length }})
                  </div>
                  <div class="flex gap-1.5">
                    <n-tooltip trigger="hover">
                      <template #trigger>
                        <n-button
                          size="tiny"
                          secondary
                          circle
                          :type="isEditingTags ? 'warning' : 'default'"
                          @click="isEditingTags = !isEditingTags"
                        >
                          <template #icon><n-icon :component="PencilOutline" /></template>
                        </n-button>
                      </template>
                      {{ isEditingTags ? '完成编辑' : '编辑标签' }}
                    </n-tooltip>
                    <n-tooltip trigger="hover">
                      <template #trigger>
                        <n-button size="tiny" secondary circle :loading="recomputing" @click="handleRecompute('tags')">
                          <template #icon><n-icon :component="RefreshOutline" /></template>
                        </n-button>
                      </template>
                      重新生成自动标签
                    </n-tooltip>
                  </div>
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

                <div v-if="image.tags.length" class="flex flex-col gap-3">
                  <template v-for="type in tagTypeOrder" :key="type">
                    <div v-if="groupedTags[type]?.length" class="flex flex-col gap-1.5">
                      <div class="text-[11px] text-gray-500 font-semibold ml-0.5">
                        {{ tagTypeMap[type] || type }}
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
                          :class="isEditingTags ? '' : 'cursor-pointer hover:brightness-125 transition-all'"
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
                <span v-else class="text-gray-500 text-xs italic">暂无标签</span>
              </div>
            </div>
          </div>
        </div>
      </div>
    </n-config-provider>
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
