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

export interface ModelJobItem {
  id: number
  imageId: number
  imageTitle: string
  thumbnailUrl: string
  capability: 'TAGS' | 'VECTORS'
  modelId: string
  status: 'PENDING' | 'RUNNING' | 'COMPLETED' | 'FAILED'
  attempts: number
  errorMessage: string | null
  createdAt: string
  updatedAt: string
  completedAt: string | null
}

export interface ModelJobsResponse {
  modelId: string
  paused: boolean
  page: number
  size: number
  totalElements: number
  pendingCount: number
  runningCount: number
  succeededCount: number
  failedCount: number
  jobs: ModelJobItem[]
}

export const analysisApi = {
  summary: async () => (await apiClient.get<AnalysisQueueSummary>('/analysis/summary')).data,
  listJobs: async (modelId: string, status?: string, page = 0, size = 50) =>
    (await apiClient.get<ModelJobsResponse>('/analysis/jobs', {
      params: { modelId, ...(status && status !== 'ALL' ? { status } : {}), page, size },
    })).data,
  clearJobs: async (modelId: string) =>
    (await apiClient.delete<{ cleared: number }>('/analysis/jobs', {
      params: { modelId },
    })).data,
  pauseModel: async (modelId: string) =>
    (await apiClient.post<{ modelId: string; paused: boolean }>('/analysis/pause', null, {
      params: { modelId },
    })).data,
  resumeModel: async (modelId: string) =>
    (await apiClient.post<{ modelId: string; paused: boolean }>('/analysis/resume', null, {
      params: { modelId },
    })).data,
  retryJob: async (jobId: number) => (await apiClient.post<{ retried: boolean }>(`/analysis/jobs/${jobId}/retry`)).data,
  retryFailed: async (modelId?: string) =>
    (await apiClient.post<{ retried: number }>('/analysis/retry-failed', null, {
      params: modelId ? { modelId } : undefined,
    })).data,
  clearFailed: async (modelId?: string) =>
    (await apiClient.delete<{ cleared: number }>('/analysis/failed', {
      params: modelId ? { modelId } : undefined,
    })).data,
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
