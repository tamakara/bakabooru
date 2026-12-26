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
  loadedBytes: number
  percent: number
  status: UploadTaskStatus
  stage: string
  errorReason: string | null
  createdAt: number
  finishedAt: number | null
}

const IMAGE_EXT_RE = /\.(jpe?g|png|webp|bmp|avif|tiff?|heic|heif)$/i

function isSupportedImageFile(f: File): boolean {
  if (f.name.startsWith('.')) return false
  if (f.type && f.type.startsWith('image/')) return true
  return IMAGE_EXT_RE.test(f.name)
}

let seq = 0

export const useUploadStore = defineStore('upload', () => {
  const queue = new PQueue({ concurrency: 3 })

  const tasks = ref<UploadTaskItem[]>([])
  const lastCompletedAt = ref(0)

  // Live speed tracking (smoothed sliding window)
  const currentSpeedBps = ref(0)
  let lastSpeedSampleTime = 0
  let lastSpeedSampleBytes = 0

  const totalCount = computed(() => tasks.value.length)
  const queuedCount = computed(() => tasks.value.filter((t) => t.status === 'QUEUED').length)
  const uploadingCount = computed(() => tasks.value.filter((t) => t.status === 'UPLOADING').length)
  const successCount = computed(() => tasks.value.filter((t) => t.status === 'SUCCESS').length)
  const duplicateCount = computed(() => tasks.value.filter((t) => t.status === 'DUPLICATE').length)
  const failedCount = computed(() => tasks.value.filter((t) => t.status === 'FAILED').length)
  const finishedCount = computed(() => successCount.value + duplicateCount.value + failedCount.value)
  const activeTotalCount = computed(() => queuedCount.value + uploadingCount.value)

  const isUploading = computed(() => activeTotalCount.value > 0)

  const totalBytes = computed(() => tasks.value.reduce((sum, t) => sum + Math.max(1, t.size), 0))
  const transferredBytes = computed(() =>
    tasks.value.reduce((sum, t) => {
      if (t.status === 'SUCCESS' || t.status === 'DUPLICATE' || t.status === 'FAILED') {
        return sum + Math.max(1, t.size)
      }
      return sum + Math.min(t.loadedBytes, Math.max(1, t.size))
    }, 0)
  )

  const overallPercent = computed(() => {
    if (totalCount.value === 0) return 0
    if (finishedCount.value === totalCount.value) return 100
    const pct = (transferredBytes.value / totalBytes.value) * 100
    return Math.min(99.9, Number(pct.toFixed(1)))
  })

  const overallStage = computed(() => {
    if (totalCount.value === 0) return '等待上传'
    if (uploadingCount.value > 0) return `正在上传（${uploadingCount.value} 个文件传输中）`
    if (queuedCount.value > 0) return '排队等待中'
    if (failedCount.value > 0) return '上传结束（存在失败项）'
    return '全部上传完成'
  })

  function sampleSpeed() {
    const now = performance.now()
    const currentBytes = transferredBytes.value
    if (lastSpeedSampleTime === 0) {
      lastSpeedSampleTime = now
      lastSpeedSampleBytes = currentBytes
      return
    }
    const elapsedSec = (now - lastSpeedSampleTime) / 1000
    if (elapsedSec >= 0.4) {
      const delta = Math.max(0, currentBytes - lastSpeedSampleBytes)
      const instant = delta / elapsedSec
      currentSpeedBps.value = currentSpeedBps.value > 0 ? currentSpeedBps.value * 0.4 + instant * 0.6 : instant
      lastSpeedSampleTime = now
      lastSpeedSampleBytes = currentBytes
    }
  }

  function findReactiveTask(id: string): UploadTaskItem | undefined {
    return tasks.value.find((t) => t.id === id)
  }

  function runTask(taskId: string) {
    queue.add(async () => {
      const item = findReactiveTask(taskId)
      if (!item) return
      item.status = 'UPLOADING'
      item.loadedBytes = 0
      item.percent = 0
      item.stage = '正在连接并传输...'
      item.errorReason = null
      try {
        const res = await imagesApi.upload(item.file, (loaded, total) => {
          const current = findReactiveTask(taskId)
          if (!current) return
          const safeTotal = Math.max(1, total || current.size)
          current.loadedBytes = Math.min(loaded, safeTotal)
          const pct = Math.min(100, Math.round((current.loadedBytes / safeTotal) * 100))
          current.percent = pct
          current.stage = pct >= 100 ? '传输完成，等待后端校验与入库...' : `正在上传 ${pct}%`
          sampleSpeed()
        })
        const current = findReactiveTask(taskId)
        if (!current) return
        current.loadedBytes = current.size
        current.percent = 100
        if (res.status === 'DUPLICATE') {
          current.status = 'DUPLICATE'
          current.stage = '已存在相同图片，自动跳过'
        } else {
          current.status = 'SUCCESS'
          current.stage = '已入库，后台分析排队中'
          lastCompletedAt.value = Date.now()
        }
        current.finishedAt = Date.now()
      } catch (err) {
        const current = findReactiveTask(taskId)
        if (current) {
          current.status = 'FAILED'
          current.stage = '上传失败'
          current.errorReason = extractErrorMessage(err, '上传失败')
          current.finishedAt = Date.now()
        }
      } finally {
        if (!isUploading.value) {
          currentSpeedBps.value = 0
          lastSpeedSampleTime = 0
          lastSpeedSampleBytes = 0
        }
      }
    })
  }

  function enqueueFiles(files: File[]) {
    const valid = files.filter(isSupportedImageFile)
    if (valid.length === 0) return 0

    const now = Date.now()
    const created: UploadTaskItem[] = valid.map((file) => ({
      id: `${now}-${++seq}`,
      file,
      filename: file.webkitRelativePath || file.name,
      size: file.size,
      loadedBytes: 0,
      percent: 0,
      status: 'QUEUED',
      stage: '排队等待上传',
      errorReason: null,
      createdAt: now,
      finishedAt: null,
    }))

    tasks.value = [...created, ...tasks.value]
    for (const item of created) {
      runTask(item.id)
    }
    return created.length
  }

  function retryTask(id: string) {
    const item = findReactiveTask(id)
    if (!item || item.status !== 'FAILED') return
    item.status = 'QUEUED'
    item.loadedBytes = 0
    item.percent = 0
    item.stage = '重新排队等待上传'
    item.errorReason = null
    item.finishedAt = null
    runTask(item.id)
  }

  function retryAllFailed() {
    const failed = tasks.value.filter((t) => t.status === 'FAILED')
    for (const item of failed) {
      item.status = 'QUEUED'
      item.loadedBytes = 0
      item.percent = 0
      item.stage = '重新排队等待上传'
      item.errorReason = null
      item.finishedAt = null
      runTask(item.id)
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
    currentSpeedBps.value = 0
  }

  return {
    tasks,
    lastCompletedAt,
    currentSpeedBps,
    totalCount,
    queuedCount,
    uploadingCount,
    successCount,
    duplicateCount,
    failedCount,
    finishedCount,
    activeTotalCount,
    totalBytes,
    transferredBytes,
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
