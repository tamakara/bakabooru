import { defineStore } from 'pinia'
import { computed, ref, watch } from 'vue'
import { darkTheme } from 'naive-ui'

export const useThemeStore = defineStore('theme', () => {
  const isDark = ref(localStorage.getItem('theme') === 'dark')

  watch(
    isDark,
    (dark) => {
      localStorage.setItem('theme', dark ? 'dark' : 'light')
      document.documentElement.classList.toggle('dark', dark)
    },
    { immediate: true }
  )

  const naiveTheme = computed(() => (isDark.value ? darkTheme : null))

  function toggleTheme() {
    isDark.value = !isDark.value
  }

  return { isDark, naiveTheme, toggleTheme }
})
