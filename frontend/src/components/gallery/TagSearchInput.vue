<script setup lang="ts">
import { onUnmounted, ref } from 'vue'
import { NAutoComplete, NInput, type AutoCompleteOption } from 'naive-ui'
import { tagsApi } from '../../api/settings'

const props = withDefaults(
  defineProps<{
    value: string
    placeholder?: string
    autosize?: boolean | { minRows?: number; maxRows?: number }
  }>(),
  {
    placeholder: '空格分隔，-排除（如 sunset -night）',
    autosize: () => ({ minRows: 2, maxRows: 5 }),
  }
)

const emit = defineEmits<{
  (e: 'update:value', value: string): void
  (e: 'submit'): void
}>()

const tagOptions = ref<AutoCompleteOption[]>([])
const isSelecting = ref(false)
const isLoading = ref(false)
let debounceTimer: ReturnType<typeof setTimeout> | null = null

onUnmounted(() => {
  if (debounceTimer) clearTimeout(debounceTimer)
})

function handleSelect(selected: string | number) {
  const val = String(selected)
  isSelecting.value = true
  const parts = props.value.split(/(\s+)/)
  parts.pop()
  const prefix = parts.join('')
  emit('update:value', `${prefix}${val} `)
  tagOptions.value = []
  setTimeout(() => {
    isSelecting.value = false
  }, 0)
}

function handleUpdateValue(value: string) {
  if (isSelecting.value) return
  emit('update:value', value)

  if (debounceTimer) clearTimeout(debounceTimer)

  if (!value || !value.trim()) {
    tagOptions.value = []
    return
  }

  const parts = value.split(/(\s+)/)
  const lastWord = parts.pop() || ''
  const isExclude = lastWord.startsWith('-')
  const query = isExclude ? lastWord.slice(1) : lastWord

  if (!query) {
    tagOptions.value = []
    return
  }

  debounceTimer = setTimeout(() => {
    searchTags(query, isExclude, lastWord)
  }, 120)
}

async function searchTags(query: string, isExclude: boolean, lastWord: string) {
  isLoading.value = true
  try {
    const list = await tagsApi.search(query, 15)
    const options = list.map((tag) => {
      const token = `${isExclude ? '-' : ''}${tag.name}`
      return { label: token, value: token }
    })
    if (options.length === 1 && options[0]?.label === lastWord) {
      tagOptions.value = []
    } else {
      tagOptions.value = options
    }
  } catch {
    tagOptions.value = []
  } finally {
    isLoading.value = false
  }
}

function handleEnter(e: KeyboardEvent) {
  if (tagOptions.value.length === 0) {
    e.preventDefault()
    emit('submit')
  }
}

function handleCtrlEnter(e: KeyboardEvent) {
  e.preventDefault()
  tagOptions.value = []
  emit('submit')
}
</script>

<template>
  <n-auto-complete
    :value="props.value"
    :options="tagOptions"
    :placeholder="placeholder"
    :get-show="() => true"
    :loading="isLoading"
    class="w-full"
    @update:value="handleUpdateValue"
    @select="handleSelect"
  >
    <template #default="{ handleInput, handleBlur, handleFocus, value }">
      <n-input
        type="textarea"
        :value="value"
        :placeholder="placeholder"
        :autosize="autosize"
        clearable
        @input="handleInput"
        @focus="handleFocus"
        @blur="handleBlur"
        @keydown.enter.exact="handleEnter"
        @keydown.ctrl.enter="handleCtrlEnter"
      />
    </template>
  </n-auto-complete>
</template>
