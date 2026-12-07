<script setup lang="ts">
import { watch } from 'vue'
import { useRouter } from 'vue-router'
import { useAuthStore } from './stores/useAuthStore'
import { useThemeStore } from './stores/useThemeStore'
useThemeStore()
const auth = useAuthStore()
const router = useRouter()
watch(() => auth.tokens, value => {
  if (!value && router.currentRoute.value.meta.private) void router.replace('/login')
})
</script>

<template><RouterView /></template>
