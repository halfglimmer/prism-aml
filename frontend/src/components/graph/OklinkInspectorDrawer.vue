<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ArrowDownLeft, ArrowUpRight, ClipboardPlus, Copy, ExternalLink, Fingerprint, Layers3, Link, Trash2, X } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import EChart from '../common/EChart.vue'
import { alerts, disposeAlert } from '../../api/prism'
import type { Annotation, Disposition, DossierAlert, Edge } from '../../api/models'
import { dateTime, errorMessage, number, riskNames, scenarioName, shorten, statusNames, tagName, tokenColor } from '../../lib/format'
import { useInvestigationStore } from '../../stores/useInvestigationStore'
import { useThemeStore } from '../../stores/useThemeStore'

const state = useInvestigationStore()
const theme = useThemeStore()
const tabs = ['全息画像', '资金对手方', '流水账本', '预警证据'] as const
const tab = ref<(typeof tabs)[number]>('全息画像')
const tag = ref('')
const note = ref('')
const opinion = ref('')
const saving = ref(false)
const disposing = ref(false)
const actionError = ref('')
const txAnnotations = ref<Annotation[]>([])
const tx = computed(() => state.selectedEdge)
const wallet = computed(() => state.details?.wallet)
const selected = computed(() => state.selection?.txHash ?? tx.value?.id ?? state.selection?.address)
const visibleAnnotations = computed(() => tx.value || state.selection?.txHash
  ? txAnnotations.value.filter(item => item.targetValue === state.selection?.txHash)
  : state.details?.annotations ?? [])
const annotationPermission = computed(() => state.selection?.txHash ? 'annotation:transaction:write' : 'annotation:address:write')
const gauge = computed(() => {
  void theme.theme
  const value = state.details?.risk.totalScore ?? 0
  return { series: [{ type: 'gauge' as const, min: 0, max: 100, center: ['50%', '61%'], radius: '93%', splitNumber: 5,
    startAngle: 207, endAngle: -27, pointer: { show: false }, axisTick: { show: false },
    splitLine: { distance: -4, length: 4, lineStyle: { color: tokenColor('muted'), opacity: .65 } },
    axisLabel: { distance: 8, color: tokenColor('muted'), fontSize: 9 }, axisLine: { lineStyle: { width: 8, color: [[1, tokenColor('raised')]] as [number, string][] } },
    progress: { show: true, roundCap: true, width: 8, itemStyle: { color: tokenColor((wallet.value?.riskLevel ?? 'LOW').toLowerCase()) } },
    detail: { valueAnimation: true, offsetCenter: [0, '3%'], color: tokenColor('text'), fontSize: 29, fontFamily: 'Consolas', formatter: (score: number) => score.toFixed(1) },
    data: [{ value }],
  }] }
})
const counterparties = computed(() => [
  { label: '流入 Top 10', icon: ArrowDownLeft, records: state.details?.topInboundCounterparties ?? [] },
  { label: '流出 Top 10', icon: ArrowUpRight, records: state.details?.topOutboundCounterparties ?? [] },
])
const weightParts = computed(() => [
  { name: '规则', value: state.details?.risk.ruleScore },
  { name: '图谱', value: state.details?.risk.graphScore },
  { name: '标签', value: state.details?.risk.tagScore },
])
watch(selected, () => { tab.value = '全息画像'; tag.value = ''; note.value = ''; opinion.value = ''; actionError.value = '' })
function other(edge: Edge) { return edge.source === state.selection?.address ? edge.target : edge.source }
function focus(edge: Edge) { state.hoverEdge = edge.id }
async function copy() {
  if (!selected.value) return
  try { await navigator.clipboard.writeText(selected.value); ElMessage.success('已复制') }
  catch { ElMessage.error('无法访问剪贴板') }
}
async function save() {
  const picked = state.selection
  if (!picked || saving.value || (!tag.value.trim() && !note.value.trim())) return
  saving.value = true
  actionError.value = ''
  try {
    const annotation = await state.saveAnnotation({ targetType: picked.txHash ? 'TRANSACTION' : 'ADDRESS',
      targetValue: picked.txHash ?? picked.address, ...(tag.value.trim() && { tagCode: tag.value.trim().toUpperCase() }),
      ...(note.value.trim() && { note: note.value.trim() }) })
    if (picked.txHash) txAnnotations.value = [...txAnnotations.value.filter(item => item.id !== annotation.id), annotation]
    if (selectionStill(picked.address, picked.txHash)) { tag.value = ''; note.value = '' }
    ElMessage.success('标注已同步')
  } catch (failure) { actionError.value = errorMessage(failure) }
  finally { saving.value = false }
}
function selectionStill(address: string, txHash: string | null) {
  return state.selection?.address === address && state.selection.txHash === txHash
}
async function remove(annotation: Annotation) {
  saving.value = true
  actionError.value = ''
  try {
    await state.removeAnnotation(annotation.id)
    txAnnotations.value = txAnnotations.value.filter(item => item.id !== annotation.id)
    if (annotation.targetType === 'TRANSACTION' && annotation.tagCode) {
      const edge = state.edges.find(item => item.txHash === annotation.targetValue)
      if (edge) edge.tags = edge.tags.filter(code => code !== annotation.tagCode)
    }
    ElMessage.success('已删除标注')
  } catch (failure) { actionError.value = errorMessage(failure) }
  finally { saving.value = false }
}
async function selectCounterparty(address: string) {
  state.focusedPeer = address
  const origin = state.selection?.address
  if (origin && !state.edges.some(edge => (edge.source === origin && edge.target === address) ||
      (edge.target === origin && edge.source === address))) await state.grow(origin, 'BOTH')
}
function showEvidencePath(item: DossierAlert) {
  const edge = state.edges.find(path => path.txHash && (item.evidence.txHashes ?? []).includes(path.txHash))
  if (edge) focus(edge)
}
function metric(value: unknown) {
  if (value == null) return '—'
  if (typeof value === 'number') return number(value, 4)
  return typeof value === 'object' ? JSON.stringify(value) : String(value)
}
async function dispose(item: DossierAlert, status: Disposition) {
  if (disposing.value) return
  disposing.value = true
  actionError.value = ''
  try {
    const matches = await alerts({ walletAddress: item.walletAddress, size: 100 })
    const match = matches.records.find(alert => alert.alertNo === item.alertNo)
    if (!match) throw new Error('当前结果中未找到该预警')
    await disposeAlert(match.id, status, opinion.value.trim() || undefined)
    opinion.value = ''
    await state.refresh()
    ElMessage.success('预警处置已更新')
  } catch (failure) { actionError.value = errorMessage(failure) }
  finally { disposing.value = false }
}
</script>

<template>
  <aside class="inspector" aria-label="右侧全息档案">
    <header class="inspector-heading"><div class="inspector-icon"><Fingerprint :size="21" /></div><div class="heading-copy"><div class="eyebrow">{{ tx || state.selection?.txHash ? 'TRANSACTION DOSSIER' : 'WALLET DOSSIER' }}</div><h2>{{ tx || state.selection?.txHash ? '交易档案' : '地址全息档案' }}</h2></div><button class="icon-button" aria-label="关闭档案" @click="state.closeInspector"><X :size="16" /></button></header>
    <div class="identity"><code :title="selected">{{ selected }}</code><button class="icon-button" title="复制标识" aria-label="复制标识" @click="copy"><Copy :size="13" /></button></div>
    <div v-if="wallet" class="chips"><span class="tag">{{ wallet.chain }}</span><span class="risk-pill" :class="'risk-' + wallet.riskLevel">{{ riskNames[wallet.riskLevel] }}</span><span v-if="wallet.communityId != null" class="tag"><Layers3 :size="12" />社群 #{{ wallet.communityId }}</span></div>
    <div class="tabs" role="tablist" aria-label="档案内容"><button v-for="value in tabs" :key="value" type="button" role="tab" :aria-selected="tab === value" @click="tab = value; state.hoverEdge = ''">{{ value }}</button></div>
    <div class="inspector-content" role="tabpanel" :aria-label="tab">
      <p v-if="actionError || state.detailError" role="alert" class="error-text">{{ actionError || state.detailError }}</p>
      <div v-if="state.detailBusy && !state.details" class="empty" role="status">读取全息档案…</div>
      <template v-if="state.details && tab === '全息画像'">
        <section v-if="tx" class="subpanel transaction">
          <h3><Link :size="14" />{{ tx.type === 'BRIDGE_LINK' ? '跨链关系' : '转账明细' }}</h3>
          <dl><dt>源地址</dt><dd class="mono">{{ shorten(tx.source) }}</dd><dt>目标地址</dt><dd class="mono">{{ shorten(tx.target) }}</dd><dt>时间</dt><dd class="mono">{{ dateTime(tx.timestamp) }}</dd><dt>{{ tx.type === 'BRIDGE_LINK' ? '跨链方向' : '金额 / Gas' }}</dt><dd class="mono">{{ tx.type === 'BRIDGE_LINK' ? tx.fromChain + ' → ' + tx.toChain : number(tx.amount) + ' ' + tx.currency + ' / ' + number(tx.gasFee, 6) }}</dd></dl>
        </section>
        <section class="subpanel score-panel">
          <div><h3>风险评分</h3><div class="gauge"><EChart :option="gauge" label="钱包风险评分仪表盘" /></div></div>
          <div class="score-details"><span v-for="part in weightParts" :key="part.name"><span>{{ part.name }}</span><b class="mono">{{ number(part.value, 1) }}</b></span><span><span>PageRank</span><b class="mono">{{ number(wallet?.pageRank, 5) }}</b></span><span><span>全网百分位</span><b class="mono">{{ number(state.details.pageRankPercentile, 1) }}%</b></span></div>
        </section>
        <section class="subpanel"><h3>链上资金</h3><dl><dt>累计流入</dt><dd class="mono">{{ number(wallet?.totalIn) }}</dd><dt>累计流出</dt><dd class="mono">{{ number(wallet?.totalOut) }}</dd><dt>交易笔数</dt><dd class="mono">{{ number(wallet?.txCount,0) }}</dd><template v-if="state.details.community"><dt>社群成员 / 平均风险</dt><dd class="mono">{{ state.details.community.memberCount }} / {{ number(state.details.community.averageRiskScore,1) }}</dd></template></dl><details v-if="state.details.communityMembers.length" class="member-list"><summary>查看同社群钱包</summary><ul><li v-for="member in state.details.communityMembers" :key="member.id"><button class="table-button mono" :title="member.address" @click="state.inspect(member.address)">{{ shorten(member.address) }}</button><span class="risk-pill" :class="'risk-' + member.riskLevel">{{ number(member.riskScore,1) }}</span></li></ul></details></section>
        <section class="subpanel annotations"><h3><ClipboardPlus :size="15" />{{ state.selection?.txHash ? '交易' : '地址' }}标签与备注</h3>
          <div class="tag-list"><span v-for="item in (tx?.tags ?? wallet?.tags ?? [])" :key="item" class="tag" :title="item">{{ tagName(item) }}</span><small v-if="!(tx?.tags ?? wallet?.tags ?? []).length" class="muted">暂无标签</small></div>
          <div v-for="annotation in visibleAnnotations" :key="annotation.id" class="saved"><div><b>{{ annotation.tagName ?? annotation.tagCode ?? '研判备注' }}</b><p>{{ annotation.note || '—' }}</p></div><button v-permission="annotationPermission" type="button" class="icon-button" aria-label="删除标注" :disabled="saving" @click="remove(annotation)"><Trash2 :size="13" /></button></div>
          <form v-if="tx?.type !== 'BRIDGE_LINK'" v-permission="annotationPermission" class="annotation-form" @submit.prevent="save">
            <input v-model="tag" class="field mono" maxlength="64" aria-label="标签代码" placeholder="标签代码（可选）"><textarea v-model="note" class="field" maxlength="4000" aria-label="研判备注" placeholder="添加研判备注"></textarea><button type="submit" class="app-button primary" :disabled="saving || (!tag.trim() && !note.trim())">{{ saving ? '同步中…' : '保存标注' }}</button>
          </form>
        </section>
      </template>
      <template v-if="state.details && tab === '资金对手方'">
        <section v-for="list in counterparties" :key="list.label" class="subpanel flow-list"><h3><component :is="list.icon" :size="15" />{{ list.label }}</h3>
          <p v-if="!list.records.length" class="empty">暂无对手方</p><table v-else class="data-table"><thead><tr><th>对手方</th><th>金额</th><th>笔数</th></tr></thead><tbody><tr v-for="row in list.records" :key="row.address" class="selectable" :class="{ focused: state.focusedPeer === row.address }"><td><button v-permission="'graph:expand'" class="table-button mono" :title="row.address" @click="selectCounterparty(row.address)">{{ shorten(row.address,6,4) }}</button><code v-if="!row.currencies.length">{{ shorten(row.address,6,4) }}</code></td><td class="mono"><span v-for="currency in row.currencies" :key="currency.currency" class="currency">{{ number(currency.amount) }} {{ currency.currency }}</span><span v-if="!row.currencies.length">{{ number(row.totalAmount) }}</span></td><td class="mono">{{ row.txCount }}</td></tr></tbody></table>
        </section>
      </template>
      <template v-if="state.details && tab === '流水账本'">
        <p v-if="!state.details.recentTransactions.length" class="empty">暂无交易流水</p>
        <table v-else class="data-table ledger"><thead><tr><th>时间</th><th>方向</th><th>对手方</th><th>金额</th><th>Gas</th></tr></thead><tbody>
          <tr v-for="edge in state.details.recentTransactions" :key="edge.id" :class="{ focused: state.hoverEdge === edge.id }" class="selectable" @mouseenter="focus(edge)" @mouseleave="state.hoverEdge = ''">
            <td class="mono">{{ dateTime(edge.timestamp) }}</td><td :class="edge.source === state.selection?.address ? 'flow-out' : 'flow-in'">{{ edge.source === state.selection?.address ? 'OUT' : 'IN' }}</td><td><button class="table-button mono" :title="edge.txHash ?? undefined" @focus="focus(edge)" @blur="state.hoverEdge = ''" @click="state.inspect(state.selection?.address ?? edge.source, edge.txHash, edge)">{{ shorten(other(edge),5,4) }}</button></td><td class="mono">{{ number(edge.amount) }} {{ edge.currency }}</td><td class="mono">{{ number(edge.gasFee,5) }}</td>
          </tr></tbody></table>
      </template>
      <template v-if="state.details && tab === '预警证据'">
        <p v-if="!state.details.alerts.length" class="empty">该地址暂无关联预警</p>
        <details v-for="item in state.details.alerts" :key="item.alertNo" class="subpanel evidence">
          <summary><span class="risk-pill" :class="'risk-' + item.riskLevel">{{ riskNames[item.riskLevel] }}</span><b>{{ scenarioName(item.typology) }}</b><small>{{ statusNames[item.status] }}</small></summary>
          <p class="mono small muted">{{ item.alertNo }} · {{ item.ruleCode }}</p>
          <table class="data-table"><thead><tr><th>指标</th><th>实测</th><th>阈值</th></tr></thead><tbody><tr v-for="key in [...new Set([...Object.keys(item.evidence.actual ?? {}),...Object.keys(item.evidence.thresholds ?? {})])]" :key="key"><td>{{ key }}</td><td class="mono">{{ metric(item.evidence.actual?.[key]) }}</td><td class="mono">{{ metric(item.evidence.thresholds?.[key]) }}</td></tr></tbody></table>
          <button v-if="item.evidence.txHashes?.length" class="table-button small" @click="showEvidencePath(item)">高亮证据路径 <ExternalLink :size="11" /></button>
          <div v-if="item.status === 'PENDING' || item.status === 'CONFIRMED'" v-permission="'alerts:handle'" class="disposal">
            <input v-model="opinion" class="field" maxlength="1000" placeholder="处置意见（可选）" aria-label="处置意见">
            <button class="app-button" :disabled="disposing" @click="dispose(item,'CONFIRMED')">核实</button><button class="app-button" :disabled="disposing" @click="dispose(item,'FALSE_POSITIVE')">误报</button><button class="app-button" :disabled="disposing" @click="dispose(item,'ESCALATED')">升级</button>
          </div>
        </details>
      </template>
    </div>
  </aside>
</template>
<style scoped>
.inspector { position:relative; z-index:8; flex:0 0 var(--inspector-width); width:var(--inspector-width); min-width:0; background:var(--panel); border-left:1px solid var(--border); display:flex; flex-direction:column; overflow:hidden; box-shadow:-5px 0 20px #0001 }.inspector-heading { display:flex; gap:10px; align-items:center; padding:14px 15px 9px }.inspector-icon { flex:none; color:var(--accent); display:grid; place-items:center; width:39px;height:39px; background:var(--accent-wash); border:1px solid var(--border); border-radius:8px }.heading-copy { flex:1 }.heading-copy h2 { margin-top:4px }.inspector-heading button { min-height:30px;width:30px }
.identity { display:flex; align-items:center; gap:5px; margin:0 15px 8px; padding:4px 5px 4px 9px; background:var(--field); border:1px solid var(--border); border-radius:7px }.identity code { min-width:0; flex:1; overflow:hidden; text-overflow:ellipsis; white-space:nowrap; color:var(--text); font:11px var(--mono) }.identity button { min-height:24px;width:25px }.chips,.tag-list { display:flex; flex-wrap:wrap; gap:5px; align-items:center }.chips { margin:0 15px 8px }.chips .tag { display:flex; gap:4px; align-items:center }
.tabs { display:grid; grid-template-columns:repeat(4,1fr); padding:0 7px; border-bottom:1px solid var(--border) }.tabs button { border:0; border-bottom:2px solid transparent; background:none; color:var(--muted); font-size:11px; white-space:nowrap; padding:9px 4px }.tabs button[aria-selected=true] { color:var(--accent); border-bottom-color:var(--accent) }
.inspector-content { overflow:auto; min-height:0; padding:10px; display:flex; flex-direction:column; gap:8px }.subpanel { min-width:0;padding:10px;border:1px solid var(--border); background:var(--field); border-radius:8px }.subpanel h3 { display:flex; align-items:center; gap:6px; font-size:12px; font-weight:680; margin-bottom:7px }.subpanel h3 svg { color:var(--accent) }
.score-panel { display:grid; grid-template-columns:1.3fr 1fr; gap:9px }.gauge { height:118px }.score-details { display:grid; gap:5px; align-content:center }.score-details span { display:flex; justify-content:space-between; color:var(--muted); font-size:11px }.score-details b { color:var(--text) }
dl { display:grid; grid-template-columns:1fr auto; gap:6px; margin:0; font-size:11px }dt { color:var(--muted) }dd { margin:0;text-align:right }.member-list { font-size:11px; color:var(--muted); margin-top:9px }.member-list li { display:flex; justify-content:space-between; margin-top:4px }
.annotations form { display:grid; gap:7px; margin-top:9px }.annotation-form .field { padding:7px 8px;font-size:11px }.annotation-form textarea { min-height:51px; resize:vertical }.annotation-form button { justify-self:start; min-height:30px }.saved { display:flex; justify-content:space-between; gap:5px; border-bottom:1px solid var(--border); padding:7px 0; margin-top:4px; font-size:11px }.saved b { color:var(--accent) }.saved p { color:var(--muted); overflow-wrap:anywhere; margin-top:2px }.saved button { min-height:26px; width:26px }
.data-table td,.data-table th { padding:7px 4px; font-size:10px; overflow-wrap:anywhere }.currency { display:block }.ledger .mono { font-size:10px }.ledger th { text-align:left }.focused td { background:var(--accent-wash) }.flow-in { color:var(--low) }.flow-out { color:var(--medium) }
.evidence summary { display:flex; flex-wrap:wrap; align-items:center; gap:6px; font-size:11px; cursor:pointer }.evidence summary small { margin-left:auto; color:var(--muted) }.evidence[open] summary { margin-bottom:8px }.evidence .table-button { display:flex;align-items:center;gap:4px;margin:7px 0 }.disposal { display:grid;grid-template-columns:repeat(3,1fr);gap:5px;margin-top:8px }.disposal input { grid-column:1/-1;font-size:11px }.disposal button { min-height:27px }
@media(max-width:1090px) { .inspector { flex-basis:min(var(--inspector-width),42vw);width:min(var(--inspector-width),42vw) } }
@media(max-width:760px) { .inspector { flex:1 1 45%; width:100%; border-left:0;border-top:1px solid var(--border) } }
</style>
