<script setup lang="ts">
import { Activity, ArrowUpRight, X } from 'lucide-vue-next'
import type { Alert } from '../../api/models'
import { dateTime, riskNames, scenarioName, shorten } from '../../lib/format'
import { useAlertStore } from '../../stores/useAlertStore'
const live = useAlertStore()
const emit = defineEmits<{ trace: [alert: Alert] }>()
</script>

<template>
  <aside class="live-drawer" aria-label="实时预警队列">
    <header><div><div class="eyebrow">LIVE ALERTS</div><h2>实时预警</h2></div><button class="icon-button" aria-label="关闭实时预警" @click="live.toggleDrawer"><X :size="17" /></button></header>
    <div class="line small muted"><Activity :size="14" /> {{ live.connection === 'connected' ? '已连接实时预警流' : '正在等待预警连接' }}<span>{{ live.queue.length }} 条</span></div>
    <div v-if="!live.queue.length" class="empty">当前会话暂无实时预警</div>
    <ul v-else>
      <li v-for="(alert, index) in live.queue" :key="alert.alertNo + index" class="alert-row" :class="'risk-' + alert.riskLevel">
        <div><span class="risk-pill">{{ riskNames[alert.riskLevel] }}</span><time>{{ dateTime(alert.createdAt) }}</time></div>
        <strong>{{ scenarioName(alert.typology) }}</strong>
        <span class="mono small muted">{{ shorten(alert.walletAddress) }} · {{ alert.alertNo }}</span>
        <button v-if="alert.walletAddress" v-permission="'graph:expand'" class="table-button small" @click="emit('trace', alert)">图谱穿透研判 <ArrowUpRight :size="13" /></button>
      </li>
    </ul>
  </aside>
</template>
<style scoped>
.live-drawer { position:fixed; z-index:45; right:0; top:var(--top-height); bottom:0; width:min(380px,100vw); background:var(--panel); border-left:1px solid var(--border); box-shadow:var(--shadow); overflow:auto }
header { display:flex; justify-content:space-between; align-items:center; padding:17px 20px } h2 { margin-top:5px }
.line { display:flex; align-items:center; gap:7px; padding:10px 20px; border-block:1px solid var(--border) }.line span { margin-left:auto }
.alert-row { display:grid; gap:8px; padding:14px 20px; border-bottom:1px solid var(--border); border-left:2px solid var(--level) }.alert-row div { display:flex; justify-content:space-between; align-items:center }.alert-row time { color:var(--subtle); font:11px var(--mono) }.alert-row button { display:flex; align-items:center; gap:4px; justify-self:start }
</style>
