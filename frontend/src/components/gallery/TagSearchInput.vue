<script setup lang="ts">
import { ref } from 'vue'
import { NAutoComplete, type AutoCompleteOption } from 'naive-ui'
import { tagsApi } from '../../api/settings'

const props = defineProps<{
  value: string
  placeholder?: string
}>()

const emit = defineEmits<{
  (e: 'update:value', value: string): void
  (e: 'submit'): void
}>()

const options = ref<AutoCompleteOption[]>([])
let timer: ReturnType<typeof setTimeout> | null = null

function currentToken(raw: string): { prefix: string; neg: boolean; token: string } {
  const parts = raw.split(/\s+/)
  const last = parts[parts.length - 1] ?? ''
  const prefix = parts.slice(0, -1).join(' ')
  const neg = last.startsWith('-')
  const token = neg ? last.slice(1) : last
  return { prefix, neg, token }
}

function handleUpdate(val: string) {
  emit('update:value', val)
  if (timer) clearTimeout(timer)
  const { prefix, neg, token } = currentToken(val)
  if (!token.trim()) {
    options.value = []
    return
  }
  timer = setTimeout(async () => {
    try {
      const list = await tagsApi.search(token.trim(), 12)
      options.value = list.map((tag) => {
        const composed = `${prefix ? prefix + ' ' : ''}${neg ? '-' : ''}${tag.name} `
        return { label: `${tag.name} (${tag.type})`, value: composed }
      })
    } catch {
      options.value = []
    }
  }, 180)
}
</script>

<template>
  <n-auto-complete
    :value="props.value"
    :options="options"
    :placeholder="props.placeholder || '空格分隔，-排除（如 sunset -night）'"
    size="small"
    clearable
    @update:value="handleUpdate"
    @keydown.enter.prevent="emit('submit')"
  />
</template>
