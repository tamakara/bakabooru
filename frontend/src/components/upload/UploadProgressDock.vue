<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useMutation, useQuery, useQueryClient } from '@tanstack/vue-query'
import { NButton, NCard, NIcon, NProgress, NTag, useMessage } from 'naive-ui'
import { ArrowSync24Regular, ChevronDown24Regular, ChevronUp24Regular, Dismiss24Regular } from '@vicons/fluent'
import { analysisApi } from '../../api/analysis'
import { useUploadStore } from '../../stores/upload'

const message = useMessage()
const queryClient = useQueryClient()
const uploadStore = useUploadStore()
const expanded = ref(false)

const { data: summary } = useQuery({
  queryKey: ['analysis-summary'],
  queryFn: analysisApi.summary,
  refetchInterval: (query) => {
    const val = query.state.data
    const active = (val?.pendingCount ?? 0) + (val?.runningCount ?? 0)
    return active > 0 || uploadStore.isUploading ? 1500 : 6000
  },
  retry: 1,
})

const aiActive = computed(() => (summary.value?.pendingCount ?? 0) + (summary.value?.runningCount ?? 0))
const aiFailed = computed(() => summary.value?.failedCount ?? 0)

watch(aiActive, (now, prev) => {
  if (prev > 0 && now === 0) {
    queryClient.invalidateQueries({ queryKey: ['gallery'] })
    queryClient.invalidateQueries({ queryKey: ['models'] })
  }
})

const visible = computed(() => uploadStore.hasActivity || aiActive.value > 0 || aiFailed.value > 0)

const uploadPercent = computed(() => {
  if (uploadStore.totalEnqueued <= 0) return 100
  const done = uploadStore.completedCount + uploadStore.duplicateCount + uploadStore.errors.length
  return Math.min(100, Math.round((done / uploadStore.totalEnqueued) * 100))
})

const retryAllMutation = useMutation({
  mutationFn: analysisApi.retryFailed,
  onSuccess: async (res) => {
    await queryClient.invalidateQueries({ queryKey: ['analysis-summary'] })
    message.success(`已重新加入 ${res.retried} 个失败任务`)
  },
})

const clearFailedMutation = useMutation({
  mutationFn: analysisApi.clearFailed,
  onSuccess: async () => {
    await queryClient.invalidateQueries({ queryKey: ['analysis-summary'] })
    message.success('已清空失败记录')
  },
})

function dismiss() {
  uploadStore.clearSummary()
  expanded.value = false
}
</script>

<template>
  <div v-if="visible" class="fixed bottom-14 right-3 sm:right-4 z-40 w-80 max-w-[calc(100vw-1.5rem)]">
    <n-card size="small" class="shadow-lg" content-style="padding: 10px 12px;">
      <div class="flex cursor-pointer items-center justify-between select-none" @click="expanded = !expanded">
        <div class="flex items-center gap-2 text-xs font-medium min-w-0">
          <span
            v-if="uploadStore.isUploading || aiActive > 0"
            class="h-2 w-2 shrink-0 animate-pulse rounded-full bg-emerald-500"
          />
          <span v-else-if="aiFailed > 0 || uploadStore.errors.length > 0" class="h-2 w-2 shrink-0 rounded-full bg-amber-500" />
          <span v-else class="h-2 w-2 shrink-0 rounded-full bg-gray-400" />

          <span class="truncate" v-if="uploadStore.isUploading">
            上传中 ({{ uploadStore.completedCount + uploadStore.duplicateCount }}/{{ uploadStore.totalEnqueued }})
          </span>
          <span class="truncate" v-else-if="aiActive > 0">
            后台分析中 · 剩余 {{ aiActive }}
          </span>
          <span class="truncate" v-else-if="aiFailed > 0 || uploadStore.errors.length > 0">
            任务异常 ({{ aiFailed + uploadStore.errors.length }})
          </span>
          <span class="truncate" v-else>
            上传完成（新增 {{ uploadStore.completedCount }}{{ uploadStore.duplicateCount ? `，跳过重复 ${uploadStore.duplicateCount}` : '' }}）
          </span>
        </div>

        <div class="flex items-center gap-1 shrink-0 ml-2">
          <n-button text size="tiny" @click.stop="expanded = !expanded">
            <template #icon>
              <n-icon>
                <ChevronDown24Regular v-if="expanded" />
                <ChevronUp24Regular v-else />
              </n-icon>
            </template>
          </n-button>
          <n-button
            v-if="!uploadStore.isUploading && aiActive === 0 && aiFailed === 0"
            text
            size="tiny"
            @click.stop="dismiss"
          >
            <template #icon><n-icon><Dismiss24Regular /></n-icon></template>
          </n-button>
        </div>
      </div>

      <div v-if="uploadStore.isUploading" class="mt-2">
        <n-progress type="line" :percentage="uploadPercent" :show-indicator="false" :height="5" />
      </div>

      <div v-if="expanded" class="mt-3 max-h-64 space-y-3 overflow-y-auto border-t border-gray-200 dark:border-neutral-800 pt-2.5 text-xs">
        <div v-if="uploadStore.hasActivity" class="space-y-1.5">
          <div class="flex items-center justify-between text-gray-500">
            <span>本次上传</span>
            <span>新增 {{ uploadStore.completedCount }} · 重复 {{ uploadStore.duplicateCount }}</span>
          </div>
          <div v-for="err in uploadStore.errors.slice(0, 5)" :key="err.id" class="text-red-500">
            <div class="truncate font-medium">{{ err.filename }}</div>
            <div class="truncate opacity-80">{{ err.reason }}</div>
          </div>
        </div>

        <div class="space-y-2">
          <div class="flex items-center justify-between text-gray-500">
            <span>后台分析队列</span>
            <div class="flex gap-1.5">
              <n-tag size="tiny" :type="aiActive > 0 ? 'info' : 'default'">队列 {{ aiActive }}</n-tag>
              <n-tag v-if="aiFailed > 0" size="tiny" type="error">失败 {{ aiFailed }}</n-tag>
            </div>
          </div>

          <div v-if="summary?.failedJobs?.length" class="space-y-1.5">
            <div
              v-for="job in summary.failedJobs.slice(0, 6)"
              :key="job.id"
              class="rounded border border-gray-200 dark:border-neutral-800 px-2 py-1"
            >
              <div class="flex justify-between gap-2">
                <span class="truncate font-medium">{{ job.imageTitle }}</span>
                <span class="shrink-0 text-gray-500">{{ job.capability }}</span>
              </div>
              <div class="truncate text-red-500">{{ job.errorMessage || '推理失败' }}</div>
            </div>

            <div class="flex justify-end gap-2 pt-1">
              <n-button size="tiny" secondary :loading="clearFailedMutation.isPending.value" @click="clearFailedMutation.mutate()">
                清空失败
              </n-button>
              <n-button size="tiny" type="primary" secondary :loading="retryAllMutation.isPending.value" @click="retryAllMutation.mutate()">
                <template #icon><n-icon><ArrowSync24Regular /></n-icon></template>
                重试全部
              </n-button>
            </div>
          </div>
        </div>
      </div>
    </n-card>
  </div>
</template>
