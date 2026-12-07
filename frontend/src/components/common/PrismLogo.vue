<script setup lang="ts">
import { useId } from 'vue'
withDefaults(defineProps<{ compact?: boolean }>(), { compact: false })
const id = useId()
</script>

<template>
  <svg v-if="compact" class="prism-logo" xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64" width="64" height="64" fill="none" role="img" aria-label="棱镜 AML">
    <defs>
      <linearGradient :id="id + '-glass'" x1="18" y1="14" x2="46" y2="50" gradientUnits="userSpaceOnUse">
        <stop offset="0%" stop-color="#38BDF8" stop-opacity=".9"/><stop offset="55%" stop-color="#6366F1" stop-opacity=".45"/><stop offset="100%" stop-color="#0F172A" stop-opacity=".85"/>
      </linearGradient>
      <linearGradient :id="id + '-beam'" x1="4" y1="34" x2="23" y2="30" gradientUnits="userSpaceOnUse">
        <stop offset="0%" stop-color="#94A3B8" stop-opacity=".1"/><stop offset="100%" class="beam"/>

      </linearGradient>
    </defs>
    <path d="M4 35L23 29" :stroke="'url(#' + id + '-beam)'" stroke-width="2.6" stroke-linecap="round"/>
    <path d="M39 27L59 19" stroke="#F43F5E" stroke-width="2.4" stroke-linecap="round"/>
    <path d="M41 32L60 32" stroke="#F59E0B" stroke-width="2.2" stroke-linecap="round"/>
    <path d="M43 37L59 45" stroke="#10B981" stroke-width="2.2" stroke-linecap="round"/>
    <polygon points="32,11 15,49 49,49" :fill="'url(#' + id + '-glass)'" stroke="#38BDF8" stroke-width="2" stroke-linejoin="round"/>
    <polygon points="32,11 26,49 49,49" fill="#38BDF8" fill-opacity=".14"/>
    <line x1="23" y1="29" x2="40" y2="31" stroke="#E0F2FE" stroke-width="1.5" stroke-opacity=".8"/>
  </svg>
  <svg v-else class="prism-logo" xmlns="http://www.w3.org/2000/svg" viewBox="0 0 240 64" width="240" height="64" fill="none" role="img" aria-label="棱镜 AML">
    <defs>
      <linearGradient :id="id + '-full'" x1="18" y1="14" x2="46" y2="50" gradientUnits="userSpaceOnUse">
        <stop offset="0%" stop-color="#38BDF8" stop-opacity=".95"/><stop offset="60%" stop-color="#6366F1" stop-opacity=".5"/><stop offset="100%" stop-color="#1E293B" stop-opacity=".9"/>
      </linearGradient>
    </defs>
    <path d="M4 35L23 29" class="beam-stroke" stroke-width="2.5" stroke-linecap="round"/>
    <path d="M39 27L57 19" stroke="#F43F5E" stroke-width="2.4" stroke-linecap="round"/>
    <path d="M41 32L58 32" stroke="#F59E0B" stroke-width="2.2" stroke-linecap="round"/>
    <path d="M43 37L57 45" stroke="#10B981" stroke-width="2.2" stroke-linecap="round"/>
    <polygon points="32,11 15,49 49,49" :fill="'url(#' + id + '-full)'" stroke="#38BDF8" stroke-width="2" stroke-linejoin="round"/>
    <line x1="23" y1="29" x2="40" y2="31" stroke="#FFFFFF" stroke-width="1.4" stroke-opacity=".85"/>
    <text x="68" y="34" fill="currentColor" font-family="Inter, -apple-system, sans-serif" font-weight="800" font-size="21" letter-spacing="2.5">PRISM</text>
    <rect x="163" y="18" width="42" height="17" rx="4" fill="#38BDF8" fill-opacity=".18" stroke="#38BDF8" stroke-width="1"/>
    <text x="171" y="31" fill="var(--accent)" font-family="JetBrains Mono, monospace" font-weight="700" font-size="11" letter-spacing="1">AML</text>
    <text x="69" y="49" fill="var(--muted)" font-family="PingFang SC, Microsoft YaHei, sans-serif" font-size="11" letter-spacing="1.2">棱镜 · 链上反洗钱情报终端</text>
  </svg>
</template>

<style scoped>
.prism-logo { display:block; color:var(--text); }
.beam { stop-color:var(--text); stop-opacity:.95; }
.beam-stroke { stroke:var(--muted); }
</style>
