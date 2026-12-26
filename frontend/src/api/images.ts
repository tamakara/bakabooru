import apiClient from './client'

export interface ImageTagDto {
  id: number
  name: string
  type: string
  score: number
  sourceType: 'AI' | 'MANUAL'
}

export interface ImageDto {
  id: number
  title: string
  fileName: string
  extension: string
  size: number
  width: number
  height: number
  hash: string
  status: 'NORMAL' | 'ANALYZING' | 'ERROR'
  viewCount: number
  analysisError?: string | null
  thumbnailUrl: string
  imageUrl: string
  tags: ImageTagDto[]
  indexedModelIds: string[]
  createdAt: string
  updatedAt: string
}

export interface ImageThumbnailDto {
  id: number
  title: string
  extension: string
  width: number
  height: number
  status: 'NORMAL' | 'ANALYZING' | 'ERROR'
  thumbnailUrl: string
  imageUrl: string
  score?: number | null
  indexedModelIds: string[]
}

export interface UploadResultDto {
  status: 'CREATED' | 'DUPLICATE'
  image: ImageDto
}

export const imagesApi = {
  upload: async (file: File, onProgress?: (loaded: number, total: number) => void) => {
    const form = new FormData()
    form.append('file', file)
    return (await apiClient.post<UploadResultDto>('/images/upload', form, {
      headers: { 'Content-Type': 'multipart/form-data' },
      onUploadProgress: (evt) => {
        if (!onProgress) return
        const total = evt.total ?? file.size
        onProgress(evt.loaded, total)
      },
    })).data
  },
  get: async (id: number) => (await apiClient.get<ImageDto>(`/images/${id}`)).data,
  updateTitle: async (id: number, title: string) =>
    (await apiClient.put<ImageDto>(`/images/${id}`, { title })).data,
  delete: async (id: number) => {
    await apiClient.delete(`/images/${id}`)
  },
  addTag: async (id: number, payload: { tagId?: number; name?: string }) =>
    (await apiClient.post<ImageDto>(`/images/${id}/tags`, payload)).data,
  removeTag: async (id: number, tagId: number) =>
    (await apiClient.delete<ImageDto>(`/images/${id}/tags/${tagId}`)).data,
  batchDelete: async (ids: number[]) => {
    await apiClient.post('/images/batch/delete', ids)
  },
  batchDownload: async (ids: number[]) => {
    const res = await apiClient.post('/images/batch/download', ids, { responseType: 'blob' })
    return res.data as Blob
  },
}
