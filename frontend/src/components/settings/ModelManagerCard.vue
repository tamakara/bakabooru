<script setup lang="ts">
import { computed, ref } from 'vue'
import { useMutation, useQuery, useQueryClient } from '@tanstack/vue-query'
import { NAlert, NButton, NCard, NPopconfirm, NProgress, NSpin, NTag, useMessage } from 'naive-ui'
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
    message.success('开始后台下载模型，完成后可直接免重启启用')
  },
  onError: (err) => message.error(extractErrorMessage(err, '触发下载失败')),
  onSettled: () => {
    busyModelId.value = null
  },
})

const enableMutation = useMutation({
  mutationFn: async (model: ModelInfoDto) => {
    busyModelId.value = model.id
    return modelsApi.enable(model.id)
  },
  onSuccess: async (model) => {
    await queryClient.invalidateQueries({ queryKey: ['models'] })
    message.success(`已热加载并启用 ${model.name}（无需重启）`)
  },
  onError: (err) => message.error(extractErrorMessage(err, '启用模型失败')),
  onSettled: () => {
    busyModelId.value = null
  },
})

const disableMutation = useMutation({
  mutationFn: async (model: ModelInfoDto) => {
    busyModelId.value = model.id
    return modelsApi.disable(model.id)
  },
  onSuccess: async (model) => {
    await queryClient.invalidateQueries({ queryKey: ['models'] })
    message.info(`已停用并释放 ${model.name} 显存`)
  },
  onError: (err) => message.error(extractErrorMessage(err, '停用失败')),
  onSettled: () => {
    busyModelId.value = null
  },
})

const deleteMutation = useMutation({
  mutationFn: async (model: ModelInfoDto) => {
    busyModelId.value = model.id
    return modelsApi.delete(model.id)
  },
  onSuccess: async (model) => {
    await queryClient.invalidateQueries({ queryKey: ['models'] })
    message.success(`已删除 ${model.name} 本地权重缓存`)
  },
  onError: (err) => message.error(extractErrorMessage(err, '删除缓存失败')),
  onSettled: () => {
    busyModelId.value = null
  },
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
  { title: '语义检索模型（任选其一启用，切换自动释放旧显存）', items: embeddingModels.value },
  { title: '自动标签模型（可选启用）', items: taggerModels.value },
])
</script>

<template>
  <n-card title="模型管理" size="small">
    <n-alert v-if="isError" type="warning" title="模型服务暂未连接" class="mb-4">
      <div class="flex items-center justify-between gap-2">
        <span>无法访问推理服务（图库浏览与关键词检索仍可正常使用）。</span>
        <n-button size="tiny" @click="refetch()">重试</n-button>
      </div>
    </n-alert>

    <!-- One-click backfill prompt when switching embedding models -->
    <n-alert v-if="activeEmbedding && missingVectorCount > 0" type="info" class="mb-4">
      <div class="flex flex-wrap items-center justify-between gap-2">
        <span>
          当前启用 <strong>{{ activeEmbedding.name }}</strong>，还有
          <strong>{{ missingVectorCount }} / {{ activeEmbedding.totalImageCount }}</strong>
          张图片尚未建立该模型向量索引。
        </span>
        <n-button size="tiny" type="primary" :loading="backfillMutation.isPending.value" @click="backfillMutation.mutate()">
          一键后台补全索引
        </n-button>
      </div>
    </n-alert>

    <n-spin :show="isLoading">
      <div class="space-y-6">
        <div v-for="section in sections" :key="section.title" class="space-y-3">
          <div class="text-xs font-semibold uppercase tracking-wide text-slate-500">{{ section.title }}</div>

          <div class="grid grid-cols-1 gap-3 md:grid-cols-2">
            <div
              v-for="model in section.items"
              :key="model.id"
              class="flex flex-col justify-between rounded-xl border p-4 transition"
              :class="model.active
                ? 'border-emerald-500 bg-emerald-50/40 dark:border-emerald-600 dark:bg-emerald-950/20'
                : 'border-slate-200 bg-white dark:border-zinc-800 dark:bg-zinc-900'"
            >
              <div class="space-y-2">
                <div class="flex items-start justify-between gap-2">
                  <div>
                    <div class="flex items-center gap-2 font-semibold">
                      <span>{{ model.name }}</span>
                      <n-tag v-if="model.active" size="tiny" type="success">当前启用</n-tag>
                      <n-tag v-else-if="model.state === 'READY'" size="tiny" :bordered="false">已下载</n-tag>
                      <n-tag v-else-if="model.state === 'DOWNLOADING'" size="tiny" type="info">下载中</n-tag>
                      <n-tag v-else-if="model.state === 'FAILED'" size="tiny" type="error">失败</n-tag>
                    </div>
                    <p class="mt-1 text-xs text-slate-500 dark:text-zinc-400">{{ model.description }}</p>
                  </div>
                </div>

                <div class="flex flex-wrap items-center gap-1.5 text-[11px]">
                  <n-tag v-for="lang in model.languages" :key="lang" size="tiny" :bordered="false">{{ lang }}</n-tag>
                  <n-tag size="tiny" :bordered="false">显存 {{ model.vramHint }}</n-tag>
                  <n-tag v-if="model.dimension" size="tiny" :bordered="false">{{ model.dimension }} 维</n-tag>
                  <n-tag v-if="model.type === 'EMBEDDING' && model.totalImageCount > 0" size="tiny" :bordered="false">
                    已索引 {{ model.indexedImageCount }}/{{ model.totalImageCount }}
                  </n-tag>
                </div>

                <!-- Live download progress -->
                <div v-if="model.state === 'DOWNLOADING'" class="space-y-1 pt-1">
                  <n-progress type="line" :percentage="model.downloadProgress" :height="6" />
                  <div class="flex justify-between text-[11px] text-slate-400">
                    <span class="truncate">{{ model.currentFile || '正在准备文件列表...' }}</span>
                    <span v-if="model.totalBytes > 0" class="shrink-0 ml-2">
                      {{ formatMB(model.downloadedBytes) }} / {{ formatMB(model.totalBytes) }}
                    </span>
                  </div>
                </div>

                <div v-if="model.errorMessage" class="rounded bg-red-50 px-2 py-1 text-xs text-red-600 dark:bg-red-950/40 dark:text-red-400">
                  {{ model.errorMessage }}
                </div>
              </div>

              <div class="mt-4 flex items-center justify-between gap-2 pt-2 border-t border-slate-100 dark:border-zinc-800">
                <a
                  :href="model.huggingFaceUrl"
                  target="_blank"
                  rel="noopener noreferrer"
                  class="text-xs text-slate-400 hover:text-emerald-600 hover:underline"
                >
                  Hugging Face
                </a>

                <div class="flex items-center gap-1.5">
                  <n-button
                    v-if="model.state === 'NOT_INSTALLED' || model.state === 'FAILED'"
                    size="tiny"
                    type="primary"
                    :loading="busyModelId === model.id"
                    @click="downloadMutation.mutate(model)"
                  >
                    {{ model.state === 'FAILED' ? '重试下载' : '下载模型' }}
                  </n-button>

                  <n-button
                    v-else-if="model.state === 'READY' && !model.active"
                    size="tiny"
                    type="primary"
                    :loading="busyModelId === model.id"
                    @click="enableMutation.mutate(model)"
                  >
                    启用
                  </n-button>

                  <n-button
                    v-else-if="model.active"
                    size="tiny"
                    secondary
                    :loading="busyModelId === model.id"
                    @click="disableMutation.mutate(model)"
                  >
                    停用
                  </n-button>

                  <n-popconfirm v-if="model.state === 'READY'" @positive-click="deleteMutation.mutate(model)">
                    <template #trigger>
                      <n-button size="tiny" quaternary type="error" :disabled="busyModelId === model.id">
                        删除缓存
                      </n-button>
                    </template>
                    删除本地权重文件？（不会删除已生成的向量与标签）
                  </n-popconfirm>
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </n-spin>
  </n-card>
</template>
