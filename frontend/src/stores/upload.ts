import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import PQueue from 'p-queue'
import { imagesApi } from '../api/images'
import { extractErrorMessage } from '../api/client'

export type UploadTaskStatus = 'QUEUED' | 'UPLOADING' | 'SUCCESS' | 'DUPLICATE' | 'FAILED'

export interface UploadTaskItem {
  id: string
  file: File
  filename: string
  size: number
  status: UploadTaskStatus
  stage: string
  errorReason: string | null
  createdAt: number
  finishedAt: number | null
}

let seq = 0

export const useUploadStore = defineStore('upload', () => {
  const queue = new PQueue({ concurrency: 3 })

  const tasks = ref<UploadTaskItem[]>([])
  const lastCompletedAt = ref(0)

  const totalCount = computed(() => tasks.value.length)
  const queuedCount = computed(() => tasks.value.filter((t) => t.status === 'QUEUED').length)
  const uploadingCount = computed(() => tasks.value.filter((t) => t.status === 'UPLOADING').length)
  const successCount = computed(() => tasks.value.filter((t) => t.status === 'SUCCESS').length)
  const duplicateCount = computed(() => tasks.value.filter((t) => t.status === 'DUPLICATE').length)
  const failedCount = computed(() => tasks.value.filter((t) => t.status === 'FAILED').length)
  const finishedCount = computed(() => successCount.value + duplicateCount.value + failedCount.value)
  const activeTotalCount = computed(() => queuedCount.value + uploadingCount.value)

  const isUploading = computed(() => activeTotalCount.value > 0)

  const overallPercent = computed(() => {
    if (totalCount.value === 0) return 0
    return Math.min(100, Number(((finishedCount.value / totalCount.value) * 100).toFixed(1)))
  })

  const overallStage = computed(() => {
    if (totalCount.value === 0) return '等待上传'
    if (uploadingCount.value > 0) return `正在上传 (${uploadingCount.value} 并发处理中)`
    if (queuedCount.value > 0) return '排队等待中'
    if (failedCount.value > 0) return '上传结束（存在失败项）'
    return '全部上传完成'
  })

  function runTask(item: UploadTaskItem) {
    queue.add(async () => {
      // Task may have been removed before starting
      if (!tasks.value.some((t) => t.id === item.id)) return
      item.status = 'UPLOADING'
      item.stage = '正在上传并校验去重...'
      item.errorReason = null
      try {
        const res = await imagesApi.upload(item.file)
        if (res.status === 'DUPLICATE') {
          item.status = 'DUPLICATE'
          item.stage = '已存在相同图片，自动跳过'
        } else {
          item.status = 'SUCCESS'
          item.stage = '已入库，后台分析排队中'
          lastCompletedAt.value = Date.now()
        }
        item.finishedAt = Date.now()
      } catch (err) {
        item.status = 'FAILED'
        item.stage = '上传失败'
        item.errorReason = extractErrorMessage(err, '上传失败')
        item.finishedAt = Date.now()
      }
    })
  }

  function enqueueFiles(files: File[]) {
    const valid = files.filter((f) => f.type.startsWith('image/') && !f.name.startsWith('.'))
    if (valid.length === 0) return 0

    const now = Date.now()
    const created: UploadTaskItem[] = valid.map((file) => ({
      id: `${now}-${++seq}`,
      file,
      filename: file.webkitRelativePath || file.name,
      size: file.size,
      status: 'QUEUED',
      stage: '排队等待上传',
      errorReason: null,
      createdAt: now,
      finishedAt: null,
    }))

    // Prepend newest batch so active tasks appear near the top
    tasks.value = [...created, ...tasks.value]
    for (const item of created) {
      runTask(item)
    }
    return created.length
  }

  function retryTask(id: string) {
    const item = tasks.value.find((t) => t.id === id)
    if (!item || item.status !== 'FAILED') return
    item.status = 'QUEUED'
    item.stage = '重新排队等待上传'
    item.errorReason = null
    item.finishedAt = null
    runTask(item)
  }

  function retryAllFailed() {
    const failed = tasks.value.filter((t) => t.status === 'FAILED')
    for (const item of failed) {
      item.status = 'QUEUED'
      item.stage = '重新排队等待上传'
      item.errorReason = null
      item.finishedAt = null
      runTask(item)
    }
    return failed.length
  }

  function removeTask(id: string) {
    tasks.value = tasks.value.filter((t) => !(t.id === id && t.status !== 'UPLOADING'))
  }

  function clearFinished() {
    tasks.value = tasks.value.filter((t) => t.status === 'QUEUED' || t.status === 'UPLOADING')
  }

  function clearAll() {
    if (isUploading.value) return
    tasks.value = []
  }

  return {
    tasks,
    lastCompletedAt,
    totalCount,
    queuedCount,
    uploadingCount,
    successCount,
    duplicateCount,
    failedCount,
    finishedCount,
    activeTotalCount,
    isUploading,
    overallPercent,
    overallStage,
    enqueueFiles,
    retryTask,
    retryAllFailed,
    removeTask,
    clearFinished,
    clearAll,
  }
})
