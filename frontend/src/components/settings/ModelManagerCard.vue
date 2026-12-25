<script setup lang="ts">
import { computed, ref } from 'vue'
import { useMutation, useQuery, useQueryClient } from '@tanstack/vue-query'
import {
  NAlert,
  NButton,
  NCard,
  NDivider,
  NPopconfirm,
  NProgress,
  NSpace,
  NSpin,
  NTag,
  NText,
  useMessage,
} from 'naive-ui'
import { modelsApi, type ModelInfoDto } from '../../api/models'
import { analysisApi } from '../../api/analysis'
import { extractErrorMessage } from '../../api/client'

const message = useMessage()
const queryClient = useQueryClient()
// Track in-flight HTTP actions independently per model ID so concurrent clicks never clobber each other
const busyIds = ref<Set<string>>(new Set())

function setBusy(id: string, busy: boolean) {
  const next = new Set(busyIds.value)
  if (busy) next.add(id)
  else next.delete(id)
  busyIds.value = next
}

const { data: models, isLoading, isError, refetch } = useQuery({
  queryKey: ['models'],
  queryFn: modelsApi.list,
  refetchInterval: (query) => {
    const items = query.state.data ?? []
    const activeWork = items.some((m) => m.state === 'DOWNLOADING' || m.loadState === 'LOADING')
    return activeWork ? 1000 : 5000
  },
  retry: 1,
})

const embeddingModels = computed(() => (models.value ?? []).filter((m) => m.type === 'EMBEDDING'))
const taggerModels = computed(() => (models.value ?? []).filter((m) => m.type === 'TAGGER'))

const activeEmbedding = computed(() => embeddingModels.value.find((m) => m.active) ?? null)
const activeTagger = computed(() => taggerModels.value.find((m) => m.active) ?? null)

const missingVectorCount = computed(() => {
  if (!activeEmbedding.value) return 0
  return Math.max(0, activeEmbedding.value.totalImageCount - activeEmbedding.value.indexedImageCount)
})

const missingTagCount = computed(() => {
  if (!activeTagger.value) return 0
  return Math.max(0, activeTagger.value.totalImageCount - activeTagger.value.indexedImageCount)
})

function formatMB(bytes: number) {
  if (!bytes || bytes <= 0) return '0 MB'
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`
}

async function handleDownload(model: ModelInfoDto) {
  setBusy(model.id, true)
  try {
    await modelsApi.download(model.id)
    await queryClient.invalidateQueries({ queryKey: ['models'] })
    message.info(`已开始后台下载 ${model.name}`)
  } catch (err) {
    message.error(extractErrorMessage(err, '下载失败'))
  } finally {
    setBusy(model.id, false)
  }
}

async function handleEnable(model: ModelInfoDto) {
  setBusy(model.id, true)
  try {
    const updated = await modelsApi.enable(model.id)
    await queryClient.invalidateQueries({ queryKey: ['models'] })
    if (updated.loadState === 'LOADED') {
      message.success(`已启用 ${model.name}`)
    } else {
      message.success(`已启用 ${model.name}，正在后台加载到显存`)
    }
  } catch (err) {
    message.error(extractErrorMessage(err, '启用模型失败'))
  } finally {
    setBusy(model.id, false)
  }
}

async function handleDisable(model: ModelInfoDto) {
  setBusy(model.id, true)
  try {
    await modelsApi.disable(model.id)
    await queryClient.invalidateQueries({ queryKey: ['models'] })
    message.info(`已停用 ${model.name}`)
  } catch (err) {
    message.error(extractErrorMessage(err, '停用失败'))
  } finally {
    setBusy(model.id, false)
  }
}

async function handleDelete(model: ModelInfoDto) {
  setBusy(model.id, true)
  try {
    await modelsApi.delete(model.id)
    await queryClient.invalidateQueries({ queryKey: ['models'] })
    message.success(`已清除 ${model.name} 本地权重`)
  } catch (err) {
    message.error(extractErrorMessage(err, '删除缓存失败'))
  } finally {
    setBusy(model.id, false)
  }
}

const backfillVectorsMutation = useMutation({
  mutationFn: () => analysisApi.backfillVectors(activeEmbedding.value?.id),
  onSuccess: async (res) => {
    await queryClient.invalidateQueries({ queryKey: ['analysis-summary'] })
    message.success(`已为 ${res.enqueued} 张图片加入向量索引队列`)
  },
  onError: (err) => message.error(extractErrorMessage(err, '提交补全任务失败')),
})

const backfillTagsMutation = useMutation({
  mutationFn: () => analysisApi.backfillTags(activeTagger.value?.id),
  onSuccess: async (res) => {
    await queryClient.invalidateQueries({ queryKey: ['analysis-summary'] })
    message.success(`已为 ${res.enqueued} 张图片加入自动标签队列`)
  },
  onError: (err) => message.error(extractErrorMessage(err, '提交补全任务失败')),
})

const sections = computed(() => [
  {
    title: '语义检索模型',
    subtitle: '用于语义搜索、以图搜图与相似图查找（同类仅启用一个）',
    items: embeddingModels.value,
  },
  {
    title: '自动标签模型',
    subtitle: '用于自动识别图像内容并生成结构化标签',
    items: taggerModels.value,
  },
])
</script>

<template>
  <n-card size="small" title="模型管理">
    <n-alert v-if="isError" type="warning" title="推理服务未连接" class="mb-4">
      <div class="flex items-center justify-between gap-2">
        <span>无法获取模型列表（图库浏览与关键词检索仍可正常使用）。</span>
        <n-button size="tiny" @click="refetch()">重试</n-button>
      </div>
    </n-alert>

    <!-- 历史图片缺失索引/标签提示 -->
    <div v-if="(activeEmbedding && missingVectorCount > 0) || (activeTagger && missingTagCount > 0)" class="mb-4 space-y-2">
      <n-alert v-if="activeEmbedding && missingVectorCount > 0" type="info">
        <div class="flex flex-wrap items-center justify-between gap-2">
          <span>
            语义模型 <strong>{{ activeEmbedding.name }}</strong>：还有
            <strong>{{ missingVectorCount }} / {{ activeEmbedding.totalImageCount }}</strong> 张图片未建立向量索引。
          </span>
          <n-button
            size="tiny"
            type="primary"
            secondary
            :loading="backfillVectorsMutation.isPending.value"
            @click="backfillVectorsMutation.mutate()"
          >
            补全向量索引
          </n-button>
        </div>
      </n-alert>

      <n-alert v-if="activeTagger && missingTagCount > 0" type="info">
        <div class="flex flex-wrap items-center justify-between gap-2">
          <span>
            标签模型 <strong>{{ activeTagger.name }}</strong>：还有
            <strong>{{ missingTagCount }} / {{ activeTagger.totalImageCount }}</strong> 张图片尚未生成自动标签。
          </span>
          <n-button
            size="tiny"
            type="primary"
            secondary
            :loading="backfillTagsMutation.isPending.value"
            @click="backfillTagsMutation.mutate()"
          >
            补全自动标签
          </n-button>
        </div>
      </n-alert>
    </div>

    <n-spin :show="isLoading">
      <div class="space-y-5">
        <section v-for="(section, idx) in sections" :key="section.title">
          <n-divider v-if="idx > 0" class="!my-4" />
          <div class="mb-3 flex flex-wrap items-baseline justify-between gap-2">
            <span class="text-sm font-medium">{{ section.title }}</span>
            <n-text depth="3" class="text-xs">{{ section.subtitle }}</n-text>
          </div>

          <div class="divide-y divide-gray-200 dark:divide-neutral-800 rounded-md border border-gray-200 dark:border-neutral-800">
            <div v-for="model in section.items" :key="model.id" class="p-3.5 flex flex-col gap-2.5">
              <div class="flex flex-wrap items-start justify-between gap-3">
                <div class="min-w-0 flex-1 space-y-1">
                  <div class="flex flex-wrap items-center gap-2">
                    <span class="font-medium text-sm">{{ model.name }}</span>

                    <!-- 启用与后台加载状态分离显示 -->
                    <n-tag v-if="model.active" size="tiny" type="success">当前启用</n-tag>
                    <n-tag v-if="model.active && model.loadState === 'LOADING'" size="tiny" type="info">
                      后台加载中...
                    </n-tag>
                    <n-tag v-else-if="model.active && model.loadState === 'LOADED'" size="tiny" :bordered="false" type="success">
                      已驻留显存
                    </n-tag>
                    <n-tag v-else-if="model.loadState === 'FAILED'" size="tiny" type="error">
                      加载失败
                    </n-tag>
                    <n-tag v-else-if="!model.active && model.state === 'READY'" size="tiny" :bordered="false">
                      已下载
                    </n-tag>
                    <n-tag v-else-if="model.state === 'DOWNLOADING'" size="tiny" type="info">
                      下载中
                    </n-tag>
                    <n-tag v-else-if="model.state === 'FAILED'" size="tiny" type="error">
                      下载失败
                    </n-tag>
                    <n-tag v-else-if="!model.active" size="tiny" :bordered="false">
                      未下载
                    </n-tag>
                  </div>

                  <n-text depth="3" class="text-xs block">{{ model.description }}</n-text>

                  <div class="flex flex-wrap items-center gap-2 pt-0.5 text-xs text-gray-500">
                    <span>{{ model.languages.join(' / ') }}</span>
                    <span>·</span>
                    <span>显存 {{ model.vramHint }}</span>
                    <template v-if="model.dimension">
                      <span>·</span>
                      <span>{{ model.dimension }} 维</span>
                    </template>
                    <template v-if="model.totalImageCount > 0">
                      <span>·</span>
                      <span>
                        {{ model.type === 'TAGGER' ? '已打标' : '已索引' }}
                        {{ model.indexedImageCount }}/{{ model.totalImageCount }}
                      </span>
                    </template>
                    <span>·</span>
                    <a
                      :href="model.huggingFaceUrl"
                      target="_blank"
                      rel="noopener noreferrer"
                      class="text-blue-600 dark:text-blue-400 hover:underline"
                    >
                      Hugging Face
                    </a>
                  </div>
                </div>

                <n-space size="small" class="shrink-0">
                  <n-button
                    v-if="model.state === 'NOT_INSTALLED' || model.state === 'FAILED'"
                    size="small"
                    type="primary"
                    secondary
                    :loading="busyIds.has(model.id)"
                    @click="handleDownload(model)"
                  >
                    {{ model.state === 'FAILED' ? '重试下载' : '下载' }}
                  </n-button>

                  <n-button
                    v-else-if="model.state === 'READY' && (!model.active || model.loadState === 'FAILED')"
                    size="small"
                    type="primary"
                    :loading="busyIds.has(model.id)"
                    @click="handleEnable(model)"
                  >
                    {{ model.loadState === 'FAILED' ? '重试加载' : '启用' }}
                  </n-button>

                  <n-button
                    v-else-if="model.active"
                    size="small"
                    secondary
                    :loading="busyIds.has(model.id)"
                    @click="handleDisable(model)"
                  >
                    停用
                  </n-button>

                  <n-popconfirm v-if="model.state === 'READY'" @positive-click="handleDelete(model)">
                    <template #trigger>
                      <n-button size="small" quaternary type="error" :disabled="busyIds.has(model.id)">
                        删除缓存
                      </n-button>
                    </template>
                    仅删除本地模型权重文件，保留已生成的向量和标签。
                  </n-popconfirm>
                </n-space>
              </div>

              <!-- 实时下载进度 -->
              <div v-if="model.state === 'DOWNLOADING'" class="space-y-1">
                <n-progress type="line" :percentage="model.downloadProgress" :height="6" />
                <div class="flex justify-between text-xs text-gray-500">
                  <span class="truncate">{{ model.currentFile || '正在获取文件列表...' }}</span>
                  <span v-if="model.totalBytes > 0" class="shrink-0 ml-2">
                    {{ formatMB(model.downloadedBytes) }} / {{ formatMB(model.totalBytes) }}
                  </span>
                </div>
              </div>

              <!-- 下载或加载错误提示 -->
              <n-alert v-if="model.errorMessage || model.loadError" type="error" :bordered="false" class="text-xs">
                {{ model.loadError || model.errorMessage }}
              </n-alert>
            </div>
          </div>
        </section>
      </div>
    </n-spin>
  </n-card>
</template>
