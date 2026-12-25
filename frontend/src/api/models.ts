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

export const modelsApi = {
  bootstrapStatus: async () => (await apiClient.get<BootstrapStatusDto>('/models/bootstrap')).data,
  retryBootstrap: async (hfToken?: string) =>
    (await apiClient.post<BootstrapStatusDto>('/models/bootstrap/retry', hfToken ? { hfToken } : {})).data,
}
