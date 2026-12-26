import apiClient from './client'
import type { ImageThumbnailDto } from './images'

export type SearchMode = 'HYBRID' | 'SEMANTIC' | 'KEYWORD'

export interface SearchRequest {
  query?: string
  mode?: SearchMode
  tags?: string
  status?: 'NORMAL' | 'ANALYZING' | 'ERROR'
  sort?: string
  randomSeed?: string
  threshold?: number
  page?: number
  size?: number
}

export interface SearchResult<T> {
  content: T[]
  page: number
  size: number
  hasNext: boolean
  mode: string
  degraded: boolean
  degradedReason?: string | null
  elapsedMs: number
}

export const searchApi = {
  search: async (req: SearchRequest) =>
    (await apiClient.post<SearchResult<ImageThumbnailDto>>('/search', req)).data,

  searchByImage: async (
    file: File,
    threshold: number,
    page: number,
    size: number,
    tags?: string,
    status?: 'NORMAL' | 'ANALYZING' | 'ERROR'
  ) => {
    const form = new FormData()
    form.append('file', file)
    return (await apiClient.post<SearchResult<ImageThumbnailDto>>('/search/image', form, {
      params: {
        threshold,
        page,
        size,
        ...(tags ? { tags } : {}),
        ...(status ? { status } : {}),
      },
      headers: { 'Content-Type': 'multipart/form-data' },
    })).data
  },

  findSimilar: async (imageId: number, threshold: number, page: number, size: number) =>
    (await apiClient.get<SearchResult<ImageThumbnailDto>>(`/search/similar/${imageId}`, {
      params: { threshold, page, size },
    })).data,
}
