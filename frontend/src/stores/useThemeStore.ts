import { computed, ref, watchEffect } from 'vue'
import { defineStore } from 'pinia'

export const useThemeStore = defineStore('theme', () => {
  const theme = ref<'dark' | 'light'>(localStorage.getItem('prism.theme') === 'light' ? 'light' : 'dark')
  const isDark = computed(() => theme.value === 'dark')
  watchEffect(() => {
    const root = document.documentElement
    root.dataset.theme = theme.value
    root.classList.toggle('dark', isDark.value)
    root.style.colorScheme = theme.value
    localStorage.setItem('prism.theme', theme.value)
  })
  function toggle() { theme.value = isDark.value ? 'light' : 'dark' }
  return { theme, isDark, toggle }
})
