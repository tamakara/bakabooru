import { defineStore } from 'pinia'
import { computed, ref, watch } from 'vue'
import { darkTheme, useOsTheme, type GlobalTheme, type GlobalThemeOverrides } from 'naive-ui'

export const useThemeStore = defineStore('theme', () => {
  const osTheme = useOsTheme()
  const saved = localStorage.getItem('theme') as 'dark' | 'light' | null

  const isDark = ref(saved ? saved === 'dark' : osTheme.value === 'dark')

  const theme = computed<GlobalTheme | null>(() => (isDark.value ? darkTheme : null))

  const themeOverrides = computed<GlobalThemeOverrides | null>(() => {
    if (isDark.value) return null
    return {
      common: {
        borderColor: '#d1d5db',
        dividerColor: '#e5e7eb',
        bodyColor: '#ffffff',
        modalColor: '#ffffff',
        popoverColor: '#ffffff',
        cardColor: '#ffffff',
      },
      Card: { borderColor: '#d1d5db' },
      Layout: {
        headerBorderColor: '#d1d5db',
        siderBorderColor: '#d1d5db',
      },
      DataTable: { borderColor: '#d1d5db' },
      List: { borderColor: '#d1d5db' },
    }
  })

  watch(
    isDark,
    (dark) => {
      document.documentElement.classList.toggle('dark', dark)
    },
    { immediate: true }
  )

  function toggleTheme() {
    isDark.value = !isDark.value
    localStorage.setItem('theme', isDark.value ? 'dark' : 'light')
  }

  return { isDark, theme, themeOverrides, toggleTheme }
})
