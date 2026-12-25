import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import PQueue from 'p-queue'
import { imagesApi } from '../api/images'
import { extractErrorMessage } from '../api/client'

export interface UploadErrorItem {
  id: string
  filename: string
  reason: string
}

export const useUploadStore = defineStore('upload', () => {
  const queue = new PQueue({ concurrency: 3 })

  const totalEnqueued = ref(0)
  const completedCount = ref(0)
  const duplicateCount = ref(0)
  const activeCount = ref(0)
  const pendingCount = ref(0)
  const errors = ref<UploadErrorItem[]>([])
  const lastCompletedAt = ref(0)

  const isUploading = computed(() => activeCount.value > 0 || pendingCount.value > 0)
  const hasActivity = computed(
    () => isUploading.value || completedCount.value > 0 || duplicateCount.value > 0 || errors.value.length > 0
  )

  function enqueueFiles(files: File[]) {
    const valid = files.filter((f) => f.type.startsWith('image/') && !f.name.startsWith('.'))
    if (valid.length === 0) return 0

    if (!isUploading.value && errors.value.length === 0) {
      totalEnqueued.value = 0
      completedCount.value = 0
      duplicateCount.value = 0
    }

    totalEnqueued.value += valid.length
    pendingCount.value += valid.length

    for (const file of valid) {
      queue.add(async () => {
        pendingCount.value = Math.max(0, pendingCount.value - 1)
        activeCount.value += 1
        try {
          const res = await imagesApi.upload(file)
          if (res.status === 'DUPLICATE') {
            duplicateCount.value += 1
          } else {
            completedCount.value += 1
            lastCompletedAt.value = Date.now()
          }
        } catch (err) {
          errors.value.unshift({
            id: `${Date.now()}-${Math.random()}`,
            filename: file.name,
            reason: extractErrorMessage(err, '上传失败'),
          })
          if (errors.value.length > 30) {
            errors.value.pop()
          }
        } finally {
          activeCount.value = Math.max(0, activeCount.value - 1)
        }
      })
    }
    return valid.length
  }

  function clearSummary() {
    if (isUploading.value) return
    totalEnqueued.value = 0
    completedCount.value = 0
    duplicateCount.value = 0
    errors.value = []
  }

  return {
    totalEnqueued,
    completedCount,
    duplicateCount,
    activeCount,
    pendingCount,
    errors,
    lastCompletedAt,
    isUploading,
    hasActivity,
    enqueueFiles,
    clearSummary,
  }
})
