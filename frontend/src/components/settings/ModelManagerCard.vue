<script setup lang="ts">
import { computed, ref } from 'vue'
import { useMutation, useQuery, useQueryClient } from '@tanstack/vue-query'
import { NAlert, NButton, NCard, NDivider, NPopconfirm, NProgress, NSpace, NSpin, NTag, NText, useMessage } from 'naive-ui'
import { modelsApi, type ModelInfoDto } from '../../api/models'
import { analysisApi } from '../../api/analysis'
import { extractErrorMessage } from '../../api/client'

const message = useMessage()
const queryClient = useQueryClient()
const busyModelId = ref<string | null>(null)

const { data: models, isLoading, isError, refetch } = useQuery({
  queryKey: ['models'],
  queryFn: modelsApi.list,
  refetchInterval: (query) => {
    const items = query.state.data ?? []
    return items.some((m) => m.state === 'DOWNLOADING') ? 1000 : 5000
  },
  retry: 1,
})

const embeddingModels = computed(() => (models.value ?? []).filter((m) => m.type === 'EMBEDDING'))
const taggerModels = computed(() => (models.value ?? []).filter((m) => m.type === 'TAGGER'))
const activeEmbedding = computed(() => embeddingModels.value.find((m) => m.active) ?? null)
const missingVectorCount = computed(() => {
  if (!activeEmbedding.value) return 0
  return Math.max(0, activeEmbedding.value.totalImageCount - activeEmbedding.value.indexedImageCount)
})

function formatMB(bytes: number) {
  if (!bytes || bytes <= 0) return '0 MB'
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`
}

const downloadMutation = useMutation({
  mutationFn: async (model: ModelInfoDto) => {
    busyModelId.value = model.id
    return modelsApi.download(model.id)
  },
  onSuccess: async () => {
    await queryClient.invalidateQueries({ queryKey: ['models'] })
    message.success('已开始后台下载，完成后可直接启用')
  },
  onError: (err) => message.error(extractErrorMessage(err, '下载失败')),
  onSettled: () => (busyModelId.value = null),
})

const enableMutation = useMutation({
  mutationFn: async (model: ModelInfoDto) => {
    busyModelId.value = model.id
    return modelsApi.enable(model.id)
  },
  onSuccess: async (model) => {
    await queryClient.invalidateQueries({ queryKey: ['models'] })
    message.success(`已启用 ${model.name}`)
  },
  onError: (err) => message.error(extractErrorMessage(err, '启用模型失败')),
  onSettled: () => (busyModelId.value = null),
})

const disableMutation = useMutation({
  mutationFn: async (model: ModelInfoDto) => {
    busyModelId.value = model.id
    return modelsApi.disable(model.id)
  },
  onSuccess: async (model) => {
    await queryClient.invalidateQueries({ queryKey: ['models'] })
    message.info(`已停用 ${model.name}`)
  },
  onError: (err) => message.error(extractErrorMessage(err, '停用失败')),
  onSettled: () => (busyModelId.value = null),
})

const deleteMutation = useMutation({
  mutationFn: async (model: ModelInfoDto) => {
    busyModelId.value = model.id
    return modelsApi.delete(model.id)
  },
  onSuccess: async (model) => {
    await queryClient.invalidateQueries({ queryKey: ['models'] })
    message.success(`已清除 ${model.name} 本地权重`)
  },
  onError: (err) => message.error(extractErrorMessage(err, '删除缓存失败')),
  onSettled: () => (busyModelId.value = null),
})

const backfillMutation = useMutation({
  mutationFn: () => analysisApi.backfillVectors(activeEmbedding.value?.id),
  onSuccess: async (res) => {
    await queryClient.invalidateQueries({ queryKey: ['analysis-summary'] })
    message.success(`已为 ${res.enqueued} 张历史图片加入后台索引队列`)
  },
  onError: (err) => message.error(extractErrorMessage(err, '提交补全任务失败')),
})

const sections = computed(() => [
  { title: '语义检索模型', subtitle: '同类同时启用一个，切换时自动释放旧模型显存', items: embeddingModels.value },
  { title: '自动标签模型', subtitle: '可选启用，用于上传时自动打标', items: taggerModels.value },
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

    <n-alert v-if="activeEmbedding && missingVectorCount > 0" type="info" class="mb-4">
      <div class="flex flex-wrap items-center justify-between gap-2">
        <span>
          当前启用 <strong>{{ activeEmbedding.name }}</strong>，还有
          <strong>{{ missingVectorCount }} / {{ activeEmbedding.totalImageCount }}</strong> 张图片未建立向量索引。
        </span>
        <n-button size="tiny" type="primary" secondary :loading="backfillMutation.isPending.value" @click="backfillMutation.mutate()">
          补全历史索引
        </n-button>
      </div>
    </n-alert>

    <n-spin :show="isLoading">
      <div class="space-y-5">
        <section v-for="(section, idx) in sections" :key="section.title">
          <n-divider v-if="idx > 0" class="!my-4" />
          <div class="mb-3 flex items-baseline justify-between gap-2">
            <span class="text-sm font-medium">{{ section.title }}</span>
            <n-text depth="3" class="text-xs">{{ section.subtitle }}</n-text>
          </div>

          <div class="divide-y divide-gray-200 dark:divide-neutral-800 rounded-md border border-gray-200 dark:border-neutral-800">
            <div
              v-for="model in section.items"
              :key="model.id"
              class="p-3.5 flex flex-col gap-2.5"
            >
              <div class="flex flex-wrap items-start justify-between gap-3">
                <div class="min-w-0 flex-1 space-y-1">
                  <div class="flex flex-wrap items-center gap-2">
                    <span class="font-medium text-sm">{{ model.name }}</span>
                    <n-tag v-if="model.active" size="tiny" type="success">当前启用</n-tag>
                    <n-tag v-else-if="model.state === 'READY'" size="tiny" :bordered="false">已就绪</n-tag>
                    <n-tag v-else-if="model.state === 'DOWNLOADING'" size="tiny" type="info">下载中</n-tag>
                    <n-tag v-else-if="model.state === 'FAILED'" size="tiny" type="error">下载失败</n-tag>
                    <n-tag v-else size="tiny" :bordered="false">未下载</n-tag>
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
                    <template v-if="model.type === 'EMBEDDING' && model.totalImageCount > 0">
                      <span>·</span>
                      <span>已索引 {{ model.indexedImageCount }}/{{ model.totalImageCount }}</span>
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
                    :loading="busyModelId === model.id"
                    @click="downloadMutation.mutate(model)"
                  >
                    {{ model.state === 'FAILED' ? '重试下载' : '下载' }}
                  </n-button>
                  <n-button
                    v-else-if="model.state === 'READY' && !model.active"
                    size="small"
                    type="primary"
                    :loading="busyModelId === model.id"
                    @click="enableMutation.mutate(model)"
                  >
                    启用
                  </n-button>
                  <n-button
                    v-else-if="model.active"
                    size="small"
                    secondary
                    :loading="busyModelId === model.id"
                    @click="disableMutation.mutate(model)"
                  >
                    停用
                  </n-button>
                  <n-popconfirm v-if="model.state === 'READY'" @positive-click="deleteMutation.mutate(model)">
                    <template #trigger>
                      <n-button size="small" quaternary type="error" :disabled="busyModelId === model.id">
                        删除缓存
                      </n-button>
                    </template>
                    仅删除本地模型权重文件，保留已生成的向量和标签。
                  </n-popconfirm>
                </n-space>
              </div>

              <div v-if="model.state === 'DOWNLOADING'" class="space-y-1">
                <n-progress type="line" :percentage="model.downloadProgress" :height="6" />
                <div class="flex justify-between text-xs text-gray-500">
                  <span class="truncate">{{ model.currentFile || '正在获取文件列表...' }}</span>
                  <span v-if="model.totalBytes > 0" class="shrink-0 ml-2">
                    {{ formatMB(model.downloadedBytes) }} / {{ formatMB(model.totalBytes) }}
                  </span>
                </div>
              </div>

              <n-alert v-if="model.errorMessage" type="error" :bordered="false" class="text-xs">
                {{ model.errorMessage }}
              </n-alert>
            </div>
          </div>
        </section>
      </div>
    </n-spin>
  </n-card>
</template>
