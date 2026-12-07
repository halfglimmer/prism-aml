<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Crosshair, FilterX, GitFork, Layers3, ScanLine, Search, Waypoints } from 'lucide-vue-next'
import ArkhamCanvas from '../../components/graph/ArkhamCanvas.vue'
import BottomFilterDock from '../../components/graph/BottomFilterDock.vue'
import OklinkInspectorDrawer from '../../components/graph/OklinkInspectorDrawer.vue'
import { alerts, demoStatus, omni } from '../../api/prism'
import { errorMessage, scenarios } from '../../lib/format'
import { useAuthStore } from '../../stores/useAuthStore'
import { useInvestigationStore } from '../../stores/useInvestigationStore'

const state = useInvestigationStore()
const auth = useAuthStore()
const route = useRoute()
const canvas = ref<InstanceType<typeof ArkhamCanvas>>()
const query = ref('')
const scenario = ref('')
const sampling = ref(false)
const sampleError = ref('')
let sampleGeneration = 0

async function trace(tx = false) {
  sampleError.value = ''
  await state.trace(query.value, tx)
}
async function sample() {
  const pattern = scenarios.find(item => item.code === scenario.value)
  if (!pattern) return
  const generation = ++sampleGeneration
  sampling.value = true
  sampleError.value = ''
  try {
    const seed = (await demoStatus().catch(() => undefined))?.seedAddresses[pattern.code]
    let address = seed
    if (!address && auth.can('alerts:history:view')) {
      const results = await alerts({ typology: pattern.code, size: 20 })
      address = results.records.filter(item => item.walletAddress).sort((a, b) => b.riskScore - a.riskScore)[0]?.walletAddress ?? undefined
    }
    if (!address && auth.can('omni:search')) {
      for (const tag of pattern.tags) {
        const results = await omni(tag)
        address = results.labels.find(item => item.targetType === 'ADDRESS')?.targetValue
        if (address) break
      }
    }
    if (generation !== sampleGeneration) return
    if (!address) throw new Error('当前库中暂无该手法的样本地址')
    query.value = address
    state.hops = 2
    state.direction = 'BOTH'
    await trace()
  } catch (failure) { if (generation === sampleGeneration) sampleError.value = errorMessage(failure) }
  finally { if (generation === sampleGeneration) sampling.value = false }
}
function saveSnapshot() {
  const coords = canvas.value?.getPositions() ?? {}
  const snapshot = {
    capturedAt: new Date().toISOString(), centerAddress: state.center,
    nodes: state.visibleNodes.map(node => ({ ...node, ...coords[node.id] })),
    edges: state.visibleEdges, communities: state.communities.filter(community =>
      state.visibleNodes.some(node => node.communityId === community.communityId)),
    filters: { timeRange: state.timeRange, minAmount: state.minAmount, onlyRisk: state.onlyRisk },
  }
  const json = JSON.stringify(snapshot, null, 2)
  try { sessionStorage.setItem('prism.graphSnapshot', json) } catch { /* The downloadable file remains available. */ }
  const url = URL.createObjectURL(new Blob([json], { type: 'application/json' }))
  const link = document.createElement('a')
  link.href = url
  link.download = 'prism-graph-' + Date.now() + '.json'
  link.click()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
  ElMessage.success('图谱快照已保存')
}
watch(() => [route.query.address, route.query.tx], ([address, tx]) => {
  const value = typeof tx === 'string' ? tx : typeof address === 'string' ? address : ''
  if (!value) return
  sampleGeneration++
  sampling.value = false
  scenario.value = ''
  query.value = value
  void trace(typeof tx === 'string')
}, { immediate: true })
onBeforeUnmount(() => { sampleGeneration++; state.reset() })
</script>

<template>
  <div class="workbench">
    <section class="graph-pane" :class="{ 'with-inspector': !!state.selection }">
      <ArkhamCanvas ref="canvas" />
      <div class="hud">
        <div class="graph-heading"><span class="graph-caption"><GitFork :size="16" /><b>资金图谱</b></span><span class="summary mono"><i class="dot"></i>{{ state.visibleNodes.length }} 节点 / {{ state.visibleEdges.length }} 路径</span></div>
        <form v-permission="'graph:expand'" class="trace-form" @submit.prevent="trace()">
          <div class="trace-field"><Search :size="15" /><input v-model="query" aria-label="钱包地址或交易哈希" placeholder="输入钱包地址或交易哈希" autocomplete="off" required></div>
          <select v-model="state.hops" class="select" aria-label="穿透层数"><option :value="1">1 跳</option><option :value="2">2 跳</option><option :value="3">3 跳</option></select>
          <select v-model="state.direction" class="select" aria-label="穿透方向"><option value="BOTH">双向</option><option value="IN">仅上游</option><option value="OUT">仅下游</option></select>
          <button type="submit" class="app-button primary" :disabled="state.busy || sampling || !query.trim()"><Crosshair :size="15" />追踪</button>
        </form>
        <div class="sample-line">
          <select v-model="scenario" v-permission="'graph:expand'" class="select" aria-label="九大洗钱手法典型样本" :disabled="sampling || state.busy" @change="sample"><option value="">九大手法典型样本</option><option v-for="item in scenarios" :key="item.code" :value="item.code">{{ item.name }}</option></select>
          <button v-if="state.hidden.length" class="app-button" @click="state.hidden = []"><FilterX :size="14" />恢复隐藏节点</button>
          <span v-if="sampling || state.busy" role="status" class="small muted">{{ sampling ? '定位样本中…' : '读取最新路径…' }}</span>
        </div>
        <p v-if="sampleError || state.error" role="alert" class="graph-error error-text">{{ sampleError || state.error }}</p>
      </div>
      <div v-if="!state.nodes.length" class="graph-empty"><span><Waypoints :size="35" :stroke-width="1.45" /></span><h2>从钱包或交易开始追踪</h2><p>输入地址、交易哈希，或选择典型样本展开上下游。</p></div>
      <div v-else class="graph-key" aria-label="风险图例"><span class="risk-HIGH"><i class="dot"></i>高危</span><span class="risk-MEDIUM"><i class="dot"></i>中危</span><span class="risk-LOW"><i class="dot"></i>低危</span><span class="bridge-key"><i></i>跨链</span><span v-if="state.showHulls"><Layers3 :size="12" /> {{ state.communities.length }} 社群</span></div>
      <BottomFilterDock @snapshot="saveSnapshot" />
    </section>
    <OklinkInspectorDrawer v-if="state.selection" v-permission="'graph:dossier:view'" />
  </div>
</template>
<style scoped>
.workbench { height:100%; min-height:490px; display:flex; overflow:hidden; position:relative }.graph-pane { position:relative; flex:1 1 0; min-width:0; container-type:inline-size; background:radial-gradient(color-mix(in srgb,var(--muted) 23%,transparent) 1px,transparent 1px) 0 0/22px 22px,var(--canvas) }
.hud { position:absolute; z-index:4; top:16px;left:16px;right:16px; display:grid; gap:7px; max-width:762px; pointer-events:none }.hud>* { pointer-events:auto }.graph-heading { display:flex; justify-content:space-between; align-items:center; gap:7px; width:max-content; max-width:100%; padding:7px 10px; background:var(--panel); border:1px solid var(--border); border-radius:7px }.graph-caption { display:flex; align-items:center; gap:7px; font-size:12px; padding-right:8px; border-right:1px solid var(--border) }.graph-caption svg { color:var(--accent) }.summary { display:flex; align-items:center; gap:5px; color:var(--muted); font-size:10px }.summary .dot { color:var(--low);width:5px;height:5px }
.trace-form,.sample-line { display:flex; align-items:center; gap:6px }.trace-form { padding:6px; background:color-mix(in srgb,var(--panel) 92%,transparent); border:1px solid var(--border); border-radius:9px; box-shadow:var(--shadow); backdrop-filter:blur(12px) }.trace-form .select { padding-inline:7px }.trace-field { display:flex; align-items:center; color:var(--accent); gap:8px; padding:0 9px; height:36px; flex:1; min-width:0; border:1px solid var(--border); border-radius:7px; background:var(--field) }.trace-field input { outline:0; border:0; color:var(--text); background:none; width:100%; font:11px var(--mono) }.trace-field input::placeholder { color:var(--subtle) }.sample-line button,.sample-line select { min-height:29px;font-size:11px }.graph-error { padding:7px 9px; width:fit-content; background:var(--panel); border:1px solid var(--border); border-radius:6px }
.graph-empty { position:absolute; inset:0; display:grid; gap:9px; place-content:center; justify-items:center; text-align:center; pointer-events:none; padding:22px }.graph-empty span { display:grid; place-items:center; width:68px;height:68px; color:var(--accent); background:var(--accent-wash); border:1px solid var(--border); border-radius:15px; margin-bottom:4px }.graph-empty p { color:var(--muted); font-size:12px }.graph-key { position:absolute; bottom:103px; right:13px; padding:7px 8px; display:flex; gap:10px; border:1px solid var(--border); background:var(--panel); border-radius:6px; color:var(--muted); font-size:10px }.graph-key span { display:flex; align-items:center; gap:4px }.graph-key .dot { color:var(--level);width:5px;height:5px }.bridge-key i { display:inline-block;width:12px;border-top:1px dashed #22D3EE }
@container (max-width:540px) { .hud { left:7px;right:7px;top:7px }.trace-form .select { min-height:32px;padding-inline:3px }.trace-form button { padding-inline:6px }.trace-form button svg { display:none }.graph-key { gap:5px;right:7px;bottom:111px } }
@media (max-width:760px) { .workbench { flex-direction:column }.graph-pane.with-inspector { min-height:300px;flex:1 1 55% } }
</style>
