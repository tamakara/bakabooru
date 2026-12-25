import apiClient from './client'

export interface AppSettings {
  'app.site-title': string
  'analysis.tag-threshold': string
  'model.hf-endpoint': string
}

export const settingsApi = {
  get: async () => (await apiClient.get<AppSettings>('/settings')).data,
  update: async (payload: Partial<AppSettings>) => (await apiClient.put<AppSettings>('/settings', payload)).data,
}

export interface TagDto {
  id: number
  name: string
  type: string
}

export const tagsApi = {
  search: async (query: string, limit = 20) =>
    (await apiClient.get<TagDto[]>('/tags', { params: { query, limit } })).data,
}
