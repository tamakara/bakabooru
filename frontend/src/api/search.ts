import apiClient from './client'
import type { ImageThumbnailDto } from './images'

export type SearchMode = 'HYBRID' | 'SEMANTIC' | 'KEYWORD'
export type ImageOrientation = 'LANDSCAPE' | 'PORTRAIT' | 'SQUARE'

export interface HardFilterParams {
  filename?: string
  tags?: string
  status?: 'NORMAL' | 'ANALYZING' | 'ERROR'
  minSize?: number
  maxSize?: number
  minLongEdge?: number
  maxLongEdge?: number
  orientations?: ImageOrientation[]
}

export interface SearchRequest extends HardFilterParams {
  query?: string
  mode?: SearchMode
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
    filters?: HardFilterParams,
    sort?: string,
    randomSeed?: string
  ) => {
    const form = new FormData()
    form.append('file', file)
    const params = new URLSearchParams()
    params.set('threshold', String(threshold))
    params.set('page', String(page))
    params.set('size', String(size))
    if (filters?.filename) params.set('filename', filters.filename)
    if (filters?.tags) params.set('tags', filters.tags)
    if (filters?.status) params.set('status', filters.status)
    if (filters?.minSize != null) params.set('minSize', String(filters.minSize))
    if (filters?.maxSize != null) params.set('maxSize', String(filters.maxSize))
    if (filters?.minLongEdge != null) params.set('minLongEdge', String(filters.minLongEdge))
    if (filters?.maxLongEdge != null) params.set('maxLongEdge', String(filters.maxLongEdge))
    if (filters?.orientations?.length) {
      for (const o of filters.orientations) params.append('orientations', o)
    }
    if (sort) params.set('sort', sort)
    if (randomSeed) params.set('randomSeed', randomSeed)
    return (await apiClient.post<SearchResult<ImageThumbnailDto>>(`/search/image?${params.toString()}`, form, {
      headers: { 'Content-Type': 'multipart/form-data' },
    })).data
  },

  findSimilar: async (imageId: number, threshold: number, page: number, size: number) =>
    (await apiClient.get<SearchResult<ImageThumbnailDto>>(`/search/similar/${imageId}`, {
      params: { threshold, page, size },
    })).data,
}
