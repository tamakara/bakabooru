<script setup lang="ts">
import { onUnmounted, ref } from 'vue'
import { NAutoComplete, NButton, NIcon, NInputGroup, type AutoCompleteOption } from 'naive-ui'
import { AddOutline } from '@vicons/ionicons5'
import { tagsApi } from '../../api/settings'

const props = withDefaults(
  defineProps<{
    placeholder?: string
  }>(),
  {
    placeholder: '输入标签（-排除），回车添加',
  }
)

const emit = defineEmits<{
  (e: 'add', raw: string): void
  (e: 'submit'): void
}>()

const draft = ref('')
const tagOptions = ref<AutoCompleteOption[]>([])
const isLoading = ref(false)
let debounceTimer: ReturnType<typeof setTimeout> | null = null

onUnmounted(() => {
  if (debounceTimer) clearTimeout(debounceTimer)
})

function commitDraft() {
  const val = draft.value.trim()
  if (!val) return
  emit('add', val)
  draft.value = ''
  tagOptions.value = []
}

function handleSelect(selected: string | number) {
  const val = String(selected).trim()
  if (!val) return
  // If user typed multiple tokens before selecting the last one, preserve earlier tokens too
  const parts = draft.value.trim().split(/\s+/)
  if (parts.length > 1) {
    parts.pop()
    emit('add', `${parts.join(' ')} ${val}`)
  } else {
    emit('add', val)
  }
  draft.value = ''
  tagOptions.value = []
}

function handleUpdateValue(value: string | null) {
  const text = value ?? ''
  draft.value = text
  if (debounceTimer) clearTimeout(debounceTimer)

  if (!text.trim()) {
    tagOptions.value = []
    return
  }

  const parts = text.split(/\s+/)
  const lastWord = parts[parts.length - 1] || ''
  const isExclude = lastWord.startsWith('-')
  const query = isExclude ? lastWord.slice(1) : lastWord

  if (!query) {
    tagOptions.value = []
    return
  }

  debounceTimer = setTimeout(() => {
    searchTags(query, isExclude)
  }, 120)
}

async function searchTags(query: string, isExclude: boolean) {
  isLoading.value = true
  try {
    const list = await tagsApi.search(query, 15)
    tagOptions.value = list.map((tag) => {
      const token = `${isExclude ? '-' : ''}${tag.name}`
      return { label: token, value: token }
    })
  } catch {
    tagOptions.value = []
  } finally {
    isLoading.value = false
  }
}

function handleKeydown(e: KeyboardEvent) {
  if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) {
    e.preventDefault()
    if (draft.value.trim()) commitDraft()
    emit('submit')
    return
  }
  if (e.key === 'Enter' && !e.shiftKey) {
    // When dropdown has no options, commit directly; when options exist, NAutoComplete handles Enter -> @select
    if (tagOptions.value.length === 0 && draft.value.trim()) {
      e.preventDefault()
      commitDraft()
    }
  }
}
</script>

<template>
  <n-input-group>
    <n-auto-complete
      :value="draft"
      :options="tagOptions"
      :placeholder="props.placeholder"
      :loading="isLoading"
      size="small"
      clearable
      clear-after-select
      class="flex-1"
      @update:value="handleUpdateValue"
      @select="handleSelect"
      @keydown="handleKeydown"
    />
    <n-button
      size="small"
      type="primary"
      secondary
      :disabled="!(draft || '').trim()"
      aria-label="添加筛选标签"
      @click="commitDraft"
    >
      <template #icon><n-icon :component="AddOutline" /></template>
    </n-button>
  </n-input-group>
</template>
