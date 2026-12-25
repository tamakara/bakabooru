import apiClient from './client'

export interface ModelInfoDto {
  id: string
  name: string
  type: 'EMBEDDING' | 'TAGGER'
  dimension: number | null
  threshold?: number | null
  defaultThreshold?: number | null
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
  indexedImageCount: number
  totalImageCount: number
}

export const modelsApi = {
  list: async () => (await apiClient.get<ModelInfoDto[]>('/models')).data,
  download: async (id: string) => (await apiClient.post<ModelInfoDto>(`/models/${id}/download`)).data,
  enable: async (id: string) => (await apiClient.post<ModelInfoDto>(`/models/${id}/enable`)).data,
  disable: async (id: string) => (await apiClient.post<ModelInfoDto>(`/models/${id}/disable`)).data,
  updateThreshold: async (id: string, threshold: number) =>
    (await apiClient.put<ModelInfoDto>(`/models/${id}/threshold`, { threshold })).data,
  delete: async (id: string) => (await apiClient.delete<ModelInfoDto>(`/models/${id}`)).data,
}
