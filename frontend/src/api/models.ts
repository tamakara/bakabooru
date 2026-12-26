import apiClient from './client'

export interface BootstrapModelItemDto {
  id: string
  name: string
  type: 'EMBEDDING' | 'TAGGER'
  vramHint: string
  huggingFaceUrl: string
  requiresAuth: boolean
  state: 'NOT_INSTALLED' | 'DOWNLOADING' | 'READY' | 'FAILED'
  loadState: 'UNLOADED' | 'LOADING' | 'LOADED' | 'FAILED'
  loaded: boolean
  downloadProgress: number
  downloadedBytes: number
  totalBytes: number
  currentFile?: string | null
  errorMessage?: string | null
}

export interface BootstrapStatusDto {
  phase: 'WAITING_SETUP' | 'CONNECTING' | 'DOWNLOADING' | 'LOADING' | 'READY' | 'FAILED'
  ready: boolean
  hasHfToken: boolean
  error?: string | null
  models: BootstrapModelItemDto[]
}

export interface RuntimeOverviewDto {
  device: string
  gpuName?: string | null
  vramUsedBytes: number
  vramTotalBytes: number
  processRssBytes: number
  totalDiskBytes: number
  reachable: boolean
}

export interface ModelCardDto {
  id: string
  name: string
  type: 'EMBEDDING' | 'TAGGER'
  dimension: number | null
  requiresAuth: boolean
  description: string
  languages: string[]
  vramHint: string
  huggingFaceUrl: string
  state: 'NOT_INSTALLED' | 'DOWNLOADING' | 'READY' | 'FAILED'
  loaded: boolean
  loadState: 'UNLOADED' | 'LOADING' | 'LOADED' | 'FAILED'
  loadError?: string | null
  active: boolean
  activating: boolean
  downloadProgress: number
  downloadedBytes: number
  totalBytes: number
  currentFile?: string | null
  errorMessage?: string | null
  diskBytes: number
  runtimeMemoryBytes: number
  computing: boolean
  activeRequests: number
  queuedRequests: number
  pendingJobs: number
  runningJobs: number
  failedJobs: number
  indexedImageCount: number
  totalImageCount: number
}

export interface ModelOverviewDto {
  runtime: RuntimeOverviewDto
  models: ModelCardDto[]
}

export const modelsApi = {
  overview: async () => (await apiClient.get<ModelOverviewDto>('/models')).data,
  download: async (id: string) => (await apiClient.post<ModelCardDto>(`/models/${id}/download`)).data,
  enable: async (id: string) => (await apiClient.post<ModelCardDto>(`/models/${id}/enable`)).data,
  disable: async (id: string) => (await apiClient.post<ModelCardDto>(`/models/${id}/disable`)).data,
  delete: async (id: string) => (await apiClient.delete<ModelCardDto>(`/models/${id}`)).data,
  bootstrapStatus: async () => (await apiClient.get<BootstrapStatusDto>('/models/bootstrap')).data,
  retryBootstrap: async (hfToken?: string) =>
    (await apiClient.post<BootstrapStatusDto>('/models/bootstrap/retry', hfToken ? { hfToken } : {})).data,
}
