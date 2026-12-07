<script setup lang="ts">
import { computed } from 'vue'
import { Download, Filter } from 'lucide-vue-next'
import { dateTime, number } from '../../lib/format'
import { useInvestigationStore } from '../../stores/useInvestigationStore'
const state = useInvestigationStore()
defineEmits<{ snapshot: [] }>()
const highAmount = computed(() => Math.max(1, ...state.edges.map(edge => Math.ceil(edge.amount))))
const time = computed<number[]>({
  get: () => state.timeRange,
  set: value => { state.timeRange = [value[0] ?? state.bounds[0], value[1] ?? state.bounds[1]] },
})
</script>
<template>
  <div class="dock">
    <div class="dock-title"><Filter :size="15" /><span>路径过滤</span></div>
    <div class="slider-block"><label>时间范围 <span class="mono">{{ dateTime(state.timeRange[0]) }} – {{ dateTime(state.timeRange[1]) }}</span></label><el-slider v-model="time" range :min="state.bounds[0]" :max="Math.max(state.bounds[0] + 1, state.bounds[1])" :disabled="state.bounds[0] === state.bounds[1]" range-start-label="转账开始时间" range-end-label="转账结束时间" :format-tooltip="dateTime" /></div>
    <div class="slider-block amount"><label>最小转账金额 <span class="mono">≥ {{ number(state.minAmount) }}</span></label><el-slider v-model="state.minAmount" :max="highAmount" :step="1" :disabled="!state.edges.length" aria-label="最小转账金额" /></div>
    <div class="switches">
      <label><el-switch v-model="state.onlyRisk" size="small" aria-label="仅显示高/中危路径" />仅高/中危</label>
      <label v-permission="'graph:cycle:highlight'"><el-switch v-model="state.showCycles" size="small" aria-label="高亮资金闭环" />资金闭环</label>
      <label><el-switch v-model="state.showHulls" size="small" aria-label="显示团伙包络" />团伙包络</label>
    </div>
    <button v-permission="'graph:snapshot:export'" class="app-button snapshot" aria-label="保存图谱快照" :disabled="!state.visibleNodes.length" @click="$emit('snapshot')"><Download :size="14" /><span>保存图谱快照</span></button>
  </div>
</template>
<style scoped>
.dock { display:flex; gap:13px; align-items:center; position:absolute; z-index:7; bottom:13px; left:13px; right:13px; background:color-mix(in srgb,var(--panel) 89%, transparent); backdrop-filter:blur(17px); border:1px solid var(--border); box-shadow:var(--shadow); border-radius:10px; padding:9px 12px; min-height:59px }
.dock-title { display:flex; gap:5px; align-items:center; color:var(--accent); font-size:11px; white-space:nowrap }.slider-block { flex:1; min-width:90px; margin:0 6px }.slider-block label { display:flex; gap:5px; flex-wrap:wrap; justify-content:space-between; font-size:10px; color:var(--muted) }.slider-block label span { color:var(--text) }.slider-block :deep(.el-slider) { height:21px }.slider-block :deep(.el-slider__button) { width:11px;height:11px }.slider-block :deep(.el-slider__runway) { height:3px }.slider-block :deep(.el-slider__bar) { height:3px }
.switches { display:flex; gap:10px; justify-content:center; flex-wrap:wrap }.switches label { display:flex; align-items:center; gap:4px; white-space:nowrap; font-size:10px; color:var(--muted) }.snapshot { min-height:31px }
@container (max-width:840px) { .dock { display:grid; grid-template-columns:1.3fr 1fr auto; gap:4px 10px }.dock-title { display:none }.switches { grid-row:2;grid-column:1/3;justify-content:start }.snapshot { grid-column:3;grid-row:1/3 }.slider-block { margin:0 3px } }
@container (max-width:460px) { .snapshot { padding-inline:8px }.snapshot span { display:none }.dock { left:7px;right:7px;padding-inline:8px } }
</style>
