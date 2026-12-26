import { defineStore } from 'pinia'
import { computed, ref, shallowRef, watch } from 'vue'
import { v4 as uuidv4 } from 'uuid'
import type { HardFilterParams, ImageOrientation } from '../api/search'

export type GalleryStatusFilter = 'NORMAL' | 'ANALYZING' | 'ERROR' | null
export type GallerySortBy = 'similarity' | 'createdAt' | 'viewCount' | 'title' | 'random'
export type GallerySortDirection = 'ASC' | 'DESC'
export type FileSizePresetKey = 'lt_100k' | '100k_500k' | '500k_2m' | '2m_10m' | 'gt_10m' | null
export type ResolutionPresetKey = 'lt_720' | '720_1080' | '1080_2k' | '2k_4k' | 'gte_4k' | null

export const FILE_SIZE_OPTIONS: Array<{
  label: string
  value: Exclude<FileSizePresetKey, null>
  minSize?: number
  maxSize?: number
}> = [
  { label: '极小 (< 100 KB)', value: 'lt_100k', maxSize: 100 * 1024 },
  { label: '100 KB - 500 KB', value: '100k_500k', minSize: 100 * 1024, maxSize: 500 * 1024 },
  { label: '500 KB - 2 MB', value: '500k_2m', minSize: 500 * 1024, maxSize: 2 * 1024 * 1024 },
  { label: '2 MB - 10 MB', value: '2m_10m', minSize: 2 * 1024 * 1024, maxSize: 10 * 1024 * 1024 },
  { label: '> 10 MB', value: 'gt_10m', minSize: 10 * 1024 * 1024 },
]

export const RESOLUTION_OPTIONS: Array<{
  label: string
  value: Exclude<ResolutionPresetKey, null>
  minLongEdge?: number
  maxLongEdge?: number
}> = [
  { label: '极小 (< 720px)', value: 'lt_720', maxLongEdge: 720 },
  { label: '小图 (720px - 1080px)', value: '720_1080', minLongEdge: 720, maxLongEdge: 1080 },
  { label: '高清 (1080px - 2K)', value: '1080_2k', minLongEdge: 1080, maxLongEdge: 2560 },
  { label: '2K (2560px - 4K)', value: '2k_4k', minLongEdge: 2560, maxLongEdge: 3840 },
  { label: '4K 及以上 (≥ 3840px)', value: 'gte_4k', minLongEdge: 3840 },
]

export interface GalleryFilterSnapshot {
  query: string
  filename: string
  tags: string[]
  status: GalleryStatusFilter
  sizePreset: FileSizePresetKey
  resolutionPreset: ResolutionPresetKey
  orientations: ImageOrientation[]
  sortBy: GallerySortBy
  sortDirection: GallerySortDirection
}

export type ActiveGalleryQuery =
  | { kind: 'TEXT'; form: GalleryFilterSnapshot; randomSeed: string }
  | {
      kind: 'IMAGE'
      file: File
      threshold: number
      form: GalleryFilterSnapshot
      seed: string
    }
  | {
      kind: 'SIMILAR'
      sourceImage: { id: number; title: string; thumbnailUrl: string }
      threshold: number
      seed: string
    }

export function buildHardFilterParams(form: GalleryFilterSnapshot): HardFilterParams {
  const sizeOpt = FILE_SIZE_OPTIONS.find((o) => o.value === form.sizePreset)
  const resOpt = RESOLUTION_OPTIONS.find((o) => o.value === form.resolutionPreset)
  return {
    filename: form.filename.trim() || undefined,
    tags: form.tags.length ? form.tags.join(' ') : undefined,
    status: form.status ?? undefined,
    minSize: sizeOpt?.minSize,
    maxSize: sizeOpt?.maxSize,
    minLongEdge: resOpt?.minLongEdge,
    maxLongEdge: resOpt?.maxLongEdge,
    orientations: form.orientations.length > 0 && form.orientations.length < 3 ? form.orientations : undefined,
  }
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
  const filename = ref('')
  const tags = ref<string[]>([])
  const status = ref<GalleryStatusFilter>(null)
  const sizePreset = ref<FileSizePresetKey>(null)
  const resolutionPreset = ref<ResolutionPresetKey>(null)
  const orientations = ref<ImageOrientation[]>([])
  const sortBy = ref<GallerySortBy>('createdAt')
  const sortDirection = ref<GallerySortDirection>('DESC')

  // Collapse sections state (preserved across route navigation)
  const expandedSections = ref<string[]>(['sort', 'filters', 'tags'])

  // Image search state (preserved across route navigation)
  const imageFile = shallowRef<File | null>(null)
  const imagePreviewUrl = ref<string | null>(null)
  const imageThreshold = ref(0.5)

  // Sider collapsed state (null = not initialized yet)
  const siderCollapsed = ref<boolean | null>(null)

  let suppressAutoSearch = false
  let queryDebounceTimer: ReturnType<typeof setTimeout> | null = null
  let filenameDebounceTimer: ReturnType<typeof setTimeout> | null = null
  let thresholdDebounceTimer: ReturnType<typeof setTimeout> | null = null

  function cancelPendingDebounces() {
    if (queryDebounceTimer) {
      clearTimeout(queryDebounceTimer)
      queryDebounceTimer = null
    }
    if (filenameDebounceTimer) {
      clearTimeout(filenameDebounceTimer)
      filenameDebounceTimer = null
    }
    if (thresholdDebounceTimer) {
      clearTimeout(thresholdDebounceTimer)
      thresholdDebounceTimer = null
    }
  }

  function createSnapshot(): GalleryFilterSnapshot {
    return {
      query: query.value,
      filename: filename.value,
      tags: [...tags.value],
      status: status.value,
      sizePreset: sizePreset.value,
      resolutionPreset: resolutionPreset.value,
      orientations: [...orientations.value],
      sortBy: sortBy.value,
      sortDirection: sortDirection.value,
    }
  }

  // Active executed query & pagination
  const page = ref(1)
  const activeQuery = shallowRef<ActiveGalleryQuery>({
    kind: 'TEXT',
    form: createSnapshot(),
    randomSeed: uuidv4(),
  })

  const activeAttributeFilterCount = computed(() => {
    let count = 0
    if (filename.value.trim()) count++
    if (status.value) count++
    if (sizePreset.value) count++
    if (resolutionPreset.value) count++
    if (orientations.value.length > 0 && orientations.value.length < 3) count++
    return count
  })

  function submitTextSearch() {
    cancelPendingDebounces()
    page.value = 1
    activeQuery.value = {
      kind: 'TEXT',
      form: createSnapshot(),
      randomSeed: uuidv4(),
    }
  }

  function submitImageSearch() {
    if (!imageFile.value) return false
    cancelPendingDebounces()
    page.value = 1
    activeQuery.value = {
      kind: 'IMAGE',
      file: imageFile.value,
      threshold: imageThreshold.value,
      form: createSnapshot(),
      seed: uuidv4(),
    }
    return true
  }

  function submitCurrentMode() {
    if (searchTab.value === 'IMAGE' && imageFile.value) {
      submitImageSearch()
    } else {
      submitTextSearch()
    }
  }

  // ===== Reactive auto-search watchers =====
  // 1. Text query: 450ms debounce; auto-defaults sort to similarity when typing a fresh query
  watch(query, (newVal, oldVal) => {
    if (suppressAutoSearch) return
    if (searchTab.value !== 'TEXT') return
    const hasText = Boolean(newVal.trim())
    const hadText = Boolean((oldVal ?? '').trim())
    if (hasText && !hadText && sortBy.value !== 'similarity') {
      suppressAutoSearch = true
      sortBy.value = 'similarity'
      suppressAutoSearch = false
    } else if (!hasText && hadText && sortBy.value === 'similarity') {
      suppressAutoSearch = true
      sortBy.value = 'createdAt'
      suppressAutoSearch = false
    }
    if (queryDebounceTimer) clearTimeout(queryDebounceTimer)
    queryDebounceTimer = setTimeout(() => {
      queryDebounceTimer = null
      submitTextSearch()
    }, 450)
  })

  // 2. Filename attribute filter: 350ms debounce
  watch(filename, () => {
    if (suppressAutoSearch) return
    if (filenameDebounceTimer) clearTimeout(filenameDebounceTimer)
    filenameDebounceTimer = setTimeout(() => {
      filenameDebounceTimer = null
      submitCurrentMode()
    }, 350)
  })

  // 3. Image similarity slider: 250ms debounce
  watch(imageThreshold, () => {
    if (suppressAutoSearch) return
    if (searchTab.value !== 'IMAGE' || !imageFile.value) return
    if (thresholdDebounceTimer) clearTimeout(thresholdDebounceTimer)
    thresholdDebounceTimer = setTimeout(() => {
      thresholdDebounceTimer = null
      submitImageSearch()
    }, 250)
  })

  // 3. Instant triggers: attributes, sort, tags
  watch(
    [status, sizePreset, resolutionPreset, orientations, sortBy, sortDirection, tags],
    () => {
      if (suppressAutoSearch) return
      submitCurrentMode()
    },
    { deep: true }
  )

  // 4. Switching between TEXT and IMAGE tabs
  watch(searchTab, (tab) => {
    if (suppressAutoSearch) return
    if (tab === 'IMAGE') {
      if (imageFile.value) submitImageSearch()
    } else {
      submitTextSearch()
    }
  })

  function setSearchImage(file: File | null) {
    if (imagePreviewUrl.value) {
      URL.revokeObjectURL(imagePreviewUrl.value)
      imagePreviewUrl.value = null
    }
    imageFile.value = file
    if (file) {
      imagePreviewUrl.value = URL.createObjectURL(file)
      if (!suppressAutoSearch && searchTab.value === 'IMAGE') {
        if (sortBy.value !== 'similarity') {
          suppressAutoSearch = true
          sortBy.value = 'similarity'
          suppressAutoSearch = false
        }
        submitImageSearch()
      }
    } else if (!suppressAutoSearch && activeQuery.value.kind === 'IMAGE') {
      if (sortBy.value === 'similarity' && !query.value.trim()) {
        suppressAutoSearch = true
        sortBy.value = 'createdAt'
        suppressAutoSearch = false
      }
      submitTextSearch()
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

  function clearAttributeFilters() {
    suppressAutoSearch = true
    filename.value = ''
    status.value = null
    sizePreset.value = null
    resolutionPreset.value = null
    orientations.value = []
    suppressAutoSearch = false
    submitCurrentMode()
  }

  function submitFindSimilar(source: { id: number; title: string; thumbnailUrl: string }) {
    cancelPendingDebounces()
    page.value = 1
    activeQuery.value = {
      kind: 'SIMILAR',
      sourceImage: source,
      threshold: 0.0,
      seed: uuidv4(),
    }
  }

  function searchByTag(tagName: string) {
    suppressAutoSearch = true
    query.value = ''
    tags.value = []
    addTagsFromInput(tagName)
    searchTab.value = 'TEXT'
    if (!expandedSections.value.includes('tags')) {
      expandedSections.value = [...expandedSections.value, 'tags']
    }
    suppressAutoSearch = false
    submitTextSearch()
  }

  function resetAll() {
    suppressAutoSearch = true
    cancelPendingDebounces()
    query.value = ''
    filename.value = ''
    tags.value = []
    status.value = null
    sizePreset.value = null
    resolutionPreset.value = null
    orientations.value = []
    sortBy.value = 'createdAt'
    sortDirection.value = 'DESC'
    setSearchImage(null)
    imageThreshold.value = 0.5
    searchTab.value = 'TEXT'
    suppressAutoSearch = false
    submitTextSearch()
  }

  return {
    searchTab,
    query,
    filename,
    tags,
    status,
    sizePreset,
    resolutionPreset,
    orientations,
    sortBy,
    sortDirection,
    expandedSections,
    activeAttributeFilterCount,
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
    clearAttributeFilters,
    submitTextSearch,
    submitImageSearch,
    submitCurrentMode,
    submitFindSimilar,
    searchByTag,
    resetAll,
  }
})
