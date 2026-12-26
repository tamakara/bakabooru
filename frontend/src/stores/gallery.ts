import { defineStore } from 'pinia'
import { computed, ref, shallowRef } from 'vue'
import { v4 as uuidv4 } from 'uuid'

export type GalleryStatusFilter = 'NORMAL' | 'ANALYZING' | 'ERROR' | null
export type GallerySortBy = 'createdAt' | 'viewCount' | 'title' | 'random'
export type GallerySortDirection = 'ASC' | 'DESC'

export interface GalleryFilterSnapshot {
  query: string
  tags: string[]
  status: GalleryStatusFilter
  sortBy: GallerySortBy
  sortDirection: GallerySortDirection
}

export type ActiveGalleryQuery =
  | { kind: 'TEXT'; form: GalleryFilterSnapshot; randomSeed: string }
  | {
      kind: 'IMAGE'
      file: File
      threshold: number
      tags: string[]
      status: GalleryStatusFilter
      seed: string
    }
  | {
      kind: 'SIMILAR'
      sourceImage: { id: number; title: string; thumbnailUrl: string }
      threshold: number
      seed: string
    }

function normalizeTagToken(raw: string): string {
  const trimmed = raw.trim()
  if (!trimmed || trimmed === '-') return ''
  const isExclude = trimmed.startsWith('-')
  const body = (isExclude ? trimmed.slice(1) : trimmed).trim()
  if (!body) return ''
  return isExclude ? `-${body}` : body
}

function tagBaseName(token: string): string {
  return token.startsWith('-') ? token.slice(1) : token
}

export const useGalleryStore = defineStore('gallery', () => {
  // Search panel state (preserved across route navigation)
  const searchTab = ref<'TEXT' | 'IMAGE'>('TEXT')
  const query = ref('')
  const tags = ref<string[]>([])
  const status = ref<GalleryStatusFilter>(null)
  const sortBy = ref<GallerySortBy>('createdAt')
  const sortDirection = ref<GallerySortDirection>('DESC')

  // Image search state (preserved across route navigation)
  const imageFile = shallowRef<File | null>(null)
  const imagePreviewUrl = ref<string | null>(null)
  const imageThreshold = ref(0.5)

  // Sider collapsed state (null = not initialized yet)
  const siderCollapsed = ref<boolean | null>(null)

  // Active executed query & pagination
  const page = ref(1)
  const activeQuery = shallowRef<ActiveGalleryQuery>({
    kind: 'TEXT',
    form: {
      query: '',
      tags: [],
      status: null,
      sortBy: 'createdAt',
      sortDirection: 'DESC',
    },
    randomSeed: uuidv4(),
  })

  const tagsQueryString = computed(() => tags.value.join(' '))

  function setSearchImage(file: File | null) {
    if (imagePreviewUrl.value) {
      URL.revokeObjectURL(imagePreviewUrl.value)
      imagePreviewUrl.value = null
    }
    imageFile.value = file
    if (file) {
      imagePreviewUrl.value = URL.createObjectURL(file)
    }
  }

  function addTagsFromInput(rawInput: string): number {
    const pieces = rawInput.trim().split(/\s+/).filter(Boolean)
    let added = 0
    for (const piece of pieces) {
      const token = normalizeTagToken(piece)
      if (!token) continue
      const base = tagBaseName(token).toLowerCase()
      const existingIdx = tags.value.findIndex((t) => tagBaseName(t).toLowerCase() === base)
      if (existingIdx !== -1) {
        // Replace existing (e.g., switching from `tag` to `-tag`)
        if (tags.value[existingIdx] !== token) {
          tags.value.splice(existingIdx, 1, token)
          added++
        }
      } else {
        tags.value.push(token)
        added++
      }
    }
    return added
  }

  function removeTag(token: string) {
    tags.value = tags.value.filter((t) => t !== token)
  }

  function toggleTagExclude(token: string) {
    const idx = tags.value.indexOf(token)
    if (idx === -1) return
    const toggled = token.startsWith('-') ? token.slice(1) : `-${token}`
    tags.value.splice(idx, 1, toggled)
  }

  function clearTags() {
    tags.value = []
  }

  function submitTextSearch() {
    page.value = 1
    activeQuery.value = {
      kind: 'TEXT',
      form: {
        query: query.value,
        tags: [...tags.value],
        status: status.value,
        sortBy: sortBy.value,
        sortDirection: sortDirection.value,
      },
      randomSeed: uuidv4(),
    }
  }

  function submitImageSearch() {
    if (!imageFile.value) return false
    page.value = 1
    activeQuery.value = {
      kind: 'IMAGE',
      file: imageFile.value,
      threshold: imageThreshold.value,
      tags: [...tags.value],
      status: status.value,
      seed: uuidv4(),
    }
    return true
  }

  function submitFindSimilar(source: { id: number; title: string; thumbnailUrl: string }) {
    page.value = 1
    activeQuery.value = {
      kind: 'SIMILAR',
      sourceImage: source,
      threshold: 0.0,
      seed: uuidv4(),
    }
  }

  function searchByTag(tagName: string) {
    query.value = ''
    tags.value = []
    addTagsFromInput(tagName)
    searchTab.value = 'TEXT'
    submitTextSearch()
  }

  function resetAll() {
    query.value = ''
    tags.value = []
    status.value = null
    sortBy.value = 'createdAt'
    sortDirection.value = 'DESC'
    setSearchImage(null)
    imageThreshold.value = 0.5
    searchTab.value = 'TEXT'
    submitTextSearch()
  }

  return {
    searchTab,
    query,
    tags,
    tagsQueryString,
    status,
    sortBy,
    sortDirection,
    imageFile,
    imagePreviewUrl,
    imageThreshold,
    siderCollapsed,
    page,
    activeQuery,
    setSearchImage,
    addTagsFromInput,
    removeTag,
    toggleTagExclude,
    clearTags,
    submitTextSearch,
    submitImageSearch,
    submitFindSimilar,
    searchByTag,
    resetAll,
  }
})
