import apiClient from './client'

export interface FailedJobItem {
  id: number
  imageId: number
  imageTitle: string
  capability: 'TAGS' | 'VECTORS'
  modelId: string
  errorMessage: string | null
  updatedAt: string
}

export interface AnalysisQueueSummary {
  pendingCount: number
  runningCount: number
  failedCount: number
  failedJobs: FailedJobItem[]
}

export const analysisApi = {
  summary: async () => (await apiClient.get<AnalysisQueueSummary>('/analysis/summary')).data,
  retryFailed: async () => (await apiClient.post<{ retried: number }>('/analysis/retry-failed')).data,
  clearFailed: async () => (await apiClient.delete<{ cleared: number }>('/analysis/failed')).data,
  backfillVectors: async (modelId?: string) =>
    (await apiClient.post<{ enqueued: number }>('/analysis/backfill-vectors', null, {
      params: modelId ? { modelId } : undefined,
    })).data,
  backfillTags: async (modelId?: string) =>
    (await apiClient.post<{ enqueued: number }>('/analysis/backfill-tags', null, {
      params: modelId ? { modelId } : undefined,
    })).data,
  enqueueTags: async (imageId: number) => (await apiClient.post(`/analysis/images/${imageId}/tags`)).data,
  enqueueVectors: async (imageId: number) => (await apiClient.post(`/analysis/images/${imageId}/vectors`)).data,
  batchTags: async (ids: number[]) => (await apiClient.post<{ enqueued: number }>('/analysis/batch/tags', { ids })).data,
  batchVectors: async (ids: number[]) => (await apiClient.post<{ enqueued: number }>('/analysis/batch/vectors', { ids })).data,
}
