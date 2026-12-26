<script setup lang="ts">
import { onUnmounted, ref } from 'vue'
import { NAutoComplete, NButton, NIcon, NInput, type AutoCompleteOption } from 'naive-ui'
import { AddOutline } from '@vicons/ionicons5'
import { tagsApi } from '../../api/settings'

const props = withDefaults(
  defineProps<{
    placeholder?: string
  }>(),
  {
    placeholder: '输入标签，-排除',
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
  const val = (draft.value ?? '').trim()
  if (!val) return
  emit('add', val)
  draft.value = ''
  tagOptions.value = []
}

function handleSelect(selected: string | number) {
  const val = String(selected).trim()
  if (!val) return
  const parts = (draft.value ?? '').trim().split(/\s+/).filter(Boolean)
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
    if ((draft.value ?? '').trim()) commitDraft()
    emit('submit')
    return
  }
  if (e.key === 'Enter' && !e.shiftKey) {
    if (tagOptions.value.length === 0 && (draft.value ?? '').trim()) {
      e.preventDefault()
      commitDraft()
    }
  }
}
</script>

<template>
  <div class="space-y-1.5">
    <n-auto-complete
      :value="draft"
      :options="tagOptions"
      :loading="isLoading"
      clear-after-select
      class="w-full"
      @update:value="handleUpdateValue"
      @select="handleSelect"
    >
      <template #default="{ handleInput, handleBlur, handleFocus, value }">
        <n-input
          type="textarea"
          :value="value"
          :placeholder="props.placeholder"
          :autosize="{ minRows: 2, maxRows: 5 }"
          clearable
          @input="handleInput"
          @focus="handleFocus"
          @blur="handleBlur"
          @keydown="handleKeydown"
        />
      </template>
    </n-auto-complete>

    <div class="flex items-center justify-between gap-2">
      <span class="text-[11px] text-gray-400 dark:text-neutral-500">回车添加，支持空格批量粘贴</span>
      <n-button
        size="tiny"
        type="primary"
        secondary
        :disabled="!(draft || '').trim()"
        @click="commitDraft"
      >
        <template #icon><n-icon :component="AddOutline" /></template>
        添加
      </n-button>
    </div>
  </div>
</template>
