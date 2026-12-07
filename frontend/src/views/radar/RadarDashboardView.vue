<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Activity, ArrowDownUp, ArrowRight, BellRing, CalendarClock, ChevronRight, CircleCheck, Database, Fingerprint, Radar, ShieldAlert } from 'lucide-vue-next'
import { useRouter } from 'vue-router'
import EChart from '../../components/common/EChart.vue'
import { demoStatus, demoStep, graphStats, radar, reports } from '../../api/prism'
import type { DemoProgress, Granularity, Radar as RadarData, Reports } from '../../api/models'
import { compact, dateTime, errorMessage, number, riskNames, scenarioName, scenarios, shorten, tokenColor } from '../../lib/format'
import { useAuthStore } from '../../stores/useAuthStore'
import { useThemeStore } from '../../stores/useThemeStore'

const auth = useAuthStore()
const theme = useThemeStore()
const router = useRouter()
const data = ref<RadarData>()
const report = ref<Reports>()
const progress = ref<DemoProgress>()
const walletCount = ref<number>()
const granularity = ref<Granularity>('DAY')
const loading = ref(false)
const initializing = ref(false)
const error = ref('')
const demoError = ref('')
let current: AbortController | undefined
let timer: number | undefined
let active = true
const steps = [{ code: 'SIMULATE', name: '生成交易' }, { code: 'ALGORITHMS', name: '计算图谱' }, { code: 'DETECT', name: '执行规则' }] as const
const done = computed(() => progress.value?.taskStatus === 'SUCCEEDED' ? 3 : progress.value?.calculated ? 2 : progress.value?.batchId ? 1 : 0)
const showDemo = computed(() => !!progress.value && (walletCount.value === 0 || initializing.value || (!!progress.value.batchId && done.value < 3)))
const metricCards = computed(() => [
  { name: '待处理预警', value: data.value?.pendingCount, icon: BellRing, color: 'medium', detail: '待研判队列' },
  { name: '今日新增预警', value: data.value?.todayNewCount, icon: CalendarClock, color: 'accent', detail: '按 UTC 统计' },
  { name: '高风险钱包', value: data.value?.highRiskWalletCount, icon: ShieldAlert, color: 'high', detail: '风险评分 ≥ 80' },
  { name: '累计监测资金量', value: data.value?.trackedTotalAmount, icon: ArrowDownUp, color: 'low',
    detail: data.value?.trackedAmounts.map(amount => compact(amount.amount) + ' ' + amount.currency).join(' · ') || '账面金额' },
])
const palette = computed(() => {
  void theme.theme
  return { text: tokenColor('muted'), subtle: tokenColor('subtle'), accent: tokenColor('accent'),
    field: tokenColor('raised'), panel: tokenColor('panel'), grid: tokenColor('grid'), border: tokenColor('border') }
})
const radarOption = computed(() => {
  const colors = palette.value
  const values = scenarios.map(scenario => data.value?.typologyDistribution[scenario.code] ?? null)
  return {
    animationDuration: 550, tooltip: { trigger: 'item' as const }, radar: {
      radius: '62%', center: ['50%', '52%'], splitNumber: 4,
      indicator: scenarios.map(scenario => ({ name: scenario.name, max: Math.max(4, ...values.map(value => value ?? 0)) })),
      axisName: { color: colors.text, fontSize: 10 }, axisNameGap: 10,
      splitLine: { lineStyle: { color: colors.grid } }, axisLine: { lineStyle: { color: colors.grid } },
      splitArea: { areaStyle: { color: [colors.panel, colors.field] } },
    }, series: [{ type: 'radar' as const, symbolSize: 5, lineStyle: { color: colors.accent, width: 2 },
      itemStyle: { color: colors.accent }, areaStyle: { color: colors.accent, opacity: .21 },
      data: data.value ? [{ name: '规则命中数', value: values.map(value => value ?? 0) }] : [] }],
  }
})
const trendOption = computed(() => {
  const colors = palette.value
  const trend = report.value?.trend ?? []
  return {
    grid: { left: 34, right: 22, top: 26, bottom: 29 },
    tooltip: { trigger: 'axis' as const, backgroundColor: colors.panel, textStyle: { color: colors.text }, borderColor: colors.grid },
    xAxis: { type: 'category' as const, boundaryGap: false, data: trend.map(item => item.period),
      axisLabel: { color: colors.subtle, fontSize: 10, formatter: (value: string) => value.slice(5) }, axisLine: { lineStyle: { color: colors.grid } }, axisTick: { show: false } },
    yAxis: { type: 'value' as const, minInterval: 1, axisLabel: { color: colors.subtle, fontSize: 10 }, splitLine: { lineStyle: { color: colors.grid, type: 'dashed' as const } } },
    series: [{ type: 'line' as const, name: '新增预警', data: trend.map(item => item.total), smooth: true, showSymbol: false,
      itemStyle: { color: colors.accent }, lineStyle: { color: colors.accent, width: 2 },
      areaStyle: { color: { type: 'linear' as const, x: 0, y: 0, x2: 0, y2: 1, colorStops: [{ offset: 0, color: colors.accent }, { offset: 1, color: colors.panel }] }, opacity: .23 } }],
  }
})
const spectrum = computed(() => (['HIGH', 'MEDIUM', 'LOW'] as const).map((risk, index) =>
  ({ name: riskNames[risk], risk, value: report.value?.riskCounts[risk] ?? 0, itemStyle: { color: ['#F43F5E', '#F59E0B', '#10B981'][index] } })))
const alertTotal = computed(() => spectrum.value.reduce((total, item) => total + item.value, 0))
const donutOption = computed(() => ({
  tooltip: { trigger: 'item' as const, backgroundColor: palette.value.panel, borderColor: palette.value.border, textStyle: { color: palette.value.text } },
  series: [{ type: 'pie' as const, radius: ['60%', '79%'], center: ['50%', '50%'], label: { show: false },
    stillShowZeroSum: false, showEmptyCircle: true, emptyCircleStyle: { color: palette.value.field },
    itemStyle: { borderRadius: 4, borderColor: palette.value.panel, borderWidth: 3 }, data: spectrum.value }],
}))
async function load() {
  current?.abort()
  const controller = new AbortController()
  current = controller
  loading.value = true
  error.value = ''
  const canRadar = auth.can('radar:workbench:view')
  const canReports = auth.can('analytics:analyst:view') || auth.can('analytics:risk:view')
  const results = await Promise.allSettled([
    canRadar ? radar(controller.signal) : Promise.resolve(undefined),
    canReports ? reports(granularity.value, controller.signal) : Promise.resolve(undefined),
    canRadar && auth.can('graph:view') ? graphStats() : Promise.resolve(undefined),
    canRadar ? demoStatus().catch(() => undefined) : Promise.resolve(undefined),
  ] as const)
  if (controller.signal.aborted) return
  if (results[0].status === 'fulfilled') data.value = results[0].value
  if (results[1].status === 'fulfilled') report.value = results[1].value
  if (results[2].status === 'fulfilled') walletCount.value = results[2].value?.walletCount
  if (results[3].status === 'fulfilled' && results[3].value && !initializing.value) progress.value = results[3].value
  const failed = results.find(item => item.status === 'rejected')
  if (failed?.status === 'rejected') error.value = errorMessage(failed.reason)
  loading.value = false
}
async function initialize() {
  if (initializing.value) return
  initializing.value = true
  demoError.value = ''
  try {
    for (const step of steps.slice(done.value)) {
      const status = await demoStep(step.code)
      if (!active) return
      progress.value = status
    }
    const deadline = Date.now() + 180_000
    while (active && done.value < 3) {
      if (progress.value?.taskStatus === 'FAILED' || progress.value?.taskStatus === 'CANCELLED') throw new Error('检测任务未成功，可以重试检测')
      if (Date.now() > deadline) throw new Error('检测仍在运行，可以继续查看进度')
      await new Promise(resolve => { timer = window.setTimeout(resolve, 1000) })
      if (active) progress.value = await demoStatus()
    }
    if (active) await load()
  } catch (failure) { if (active) demoError.value = errorMessage(failure) }
  finally { if (active) initializing.value = false }
}
function trace(address: string) {
  if (auth.can('graph:expand')) void router.push({ name: 'graph', query: { address } })
}
watch(granularity, () => void load())
onMounted(() => void load())
onBeforeUnmount(() => { active = false; current?.abort(); clearTimeout(timer) })
</script>

<template>
  <div class="radar-view">
    <header class="view-heading"><div><div class="eyebrow"><Radar :size="15" /> {{ auth.can('radar:workbench:view') ? 'INTELLIGENCE RADAR' : 'RISK ANALYTICS' }}</div><h1>{{ auth.can('radar:workbench:view') ? '态势雷达' : '风险统计' }}</h1></div><button class="app-button" :disabled="loading" @click="load"><Activity :size="14" />{{ loading ? '同步中' : '刷新数据' }}</button></header>
    <p v-if="error" class="error-text" role="alert">{{ error }}</p>
    <section v-if="showDemo" v-permission="'radar:workbench:view'" class="demo panel">
      <div class="demo-icon"><Database :size="25" /></div><div class="demo-copy"><h2>初始化九大洗钱手法演示数据</h2><p class="small muted">生成仿真交易，计算 PageRank 和 Louvain 社群，再执行九类检测规则。</p><p v-if="demoError" class="error-text" role="alert">{{ demoError }}</p></div>
      <div v-if="initializing || done > 0" class="steps" :aria-label="'演示初始化进度 ' + done + '/3'"><div v-for="(step,index) in steps" :key="step.code" :class="{ completed: done > index, running: initializing && done === index }"><CircleCheck v-if="done > index" :size="15" /><i v-else class="dot" />{{ step.name }}</div></div>
      <button class="app-button primary" :disabled="initializing" @click="initialize">{{ initializing ? '正在初始化…' : done > 0 ? '继续初始化' : '初始化演示数据' }} <ArrowRight :size="15" /></button>
    </section>
    <div v-if="auth.can('radar:workbench:view')" class="metrics">
      <article v-for="metric in metricCards" :key="metric.name" class="metric panel" :style="{ '--metric-color': 'var(--' + metric.color + ')' }"><div class="metric-header"><span>{{ metric.name }}</span><component :is="metric.icon" :size="17" /></div><strong class="mono">{{ compact(metric.value) }}</strong><small :title="metric.detail">{{ metric.detail }}</small></article>
    </div>
    <div class="chart-grid" :class="{ 'reports-only': !auth.can('radar:workbench:view') }">
      <section v-if="auth.can('radar:workbench:view')" class="panel radar-card"><header class="panel-heading"><h2>洗钱手法命中</h2><span class="small muted">9 类规则</span></header><div class="chart"><EChart :option="radarOption" label="九类洗钱手法命中雷达图" /></div></section>
      <section class="panel trend-card"><header class="panel-heading"><h2>预警趋势</h2><select v-model="granularity" class="select compact" aria-label="预警趋势粒度"><option value="DAY">按日</option><option value="WEEK">按周</option><option value="MONTH">按月</option></select></header><div class="chart"><EChart :option="trendOption" label="预警趋势面积折线图" /></div></section>
      <section class="panel spectrum-card"><header class="panel-heading"><h2>风险等级光谱</h2></header><div class="donut"><EChart :option="donutOption" label="高、中、低危预警环形图" /><div class="donut-label"><strong class="mono">{{ report ? number(alertTotal,0) : '—' }}</strong><small class="muted">预警总数</small></div></div><div class="legend"><span v-for="item in spectrum" :key="item.risk" :class="'risk-' + item.risk"><i class="dot"></i>{{ item.name }}<b class="mono">{{ report ? item.value : '—' }}</b></span></div></section>
    </div>
    <div v-if="auth.can('radar:workbench:view')" class="intel-grid">
      <section class="panel intel-table"><header class="panel-heading"><h2><Fingerprint :size="16" /> 高风险核心钱包</h2><span class="small muted">Top 10</span></header><div v-if="!data?.topRiskWallets.length" class="empty">{{ loading ? '正在读取钱包排行…' : '暂无高风险钱包' }}</div>
        <table v-else class="data-table"><thead><tr><th>钱包地址</th><th>链</th><th>风险分</th><th>PageRank</th><th></th></tr></thead><tbody><tr v-for="wallet in data.topRiskWallets" :key="wallet.address" class="selectable" @click="trace(wallet.address)"><td><button v-permission="'graph:expand'" :title="wallet.address" class="table-button mono" @click.stop="trace(wallet.address)">{{ shorten(wallet.address, 11, 7) }}</button><span v-if="!auth.can('graph:expand')" class="mono">{{ shorten(wallet.address) }}</span></td><td><span class="tag">{{ wallet.chain }}</span></td><td><span class="risk-pill risk-HIGH">{{ number(wallet.riskScore,1) }}</span></td><td class="mono">{{ number(wallet.pageRank,4) }}</td><td><button v-permission="'graph:expand'" class="arrow-button" aria-label="追踪钱包" @click.stop="trace(wallet.address)"><ChevronRight :size="15" /></button></td></tr></tbody></table>
      </section>
      <section class="panel intel-table"><header class="panel-heading"><h2><Activity :size="16" /> 最新预警</h2><RouterLink v-permission="'alerts:history:view'" class="small accent" to="/alerts">查看全部</RouterLink></header><div v-if="!data?.recentAlerts.length" class="empty">暂无预警动态</div><ul v-else class="recent"><li v-for="item in data.recentAlerts" :key="item.id"><i class="dot" :class="'risk-' + item.riskLevel"></i><button v-if="item.walletAddress && auth.can('graph:expand')" type="button" class="table-button" :title="item.walletAddress" @click="trace(item.walletAddress)">{{ scenarioName(item.typology) }}</button><span v-else>{{ scenarioName(item.typology) }}</span><time class="mono muted">{{ dateTime(item.createdAt) }}</time></li></ul></section>
    </div>
    <section v-else class="panel intel-table"><header class="panel-heading"><h2>规则命中排行</h2></header><div v-if="!report?.ruleRanking.length" class="empty">暂无规则命中</div><table v-else class="data-table"><thead><tr><th>规则</th><th>命中次数</th></tr></thead><tbody><tr v-for="rule in report.ruleRanking" :key="rule.ruleId"><td>{{ rule.ruleName }}</td><td class="mono">{{ rule.hits }}</td></tr></tbody></table></section>
  </div>
</template>
<style scoped>
.radar-view { max-width:1620px; margin:auto; padding:29px clamp(16px,2.3vw,34px) 30px; display:grid; gap:17px }.view-heading { display:flex; justify-content:space-between; gap:12px; align-items:end; padding:0 0 4px }.eyebrow { display:flex; align-items:center; gap:8px; margin-bottom:7px }
.demo { display:flex; flex-wrap:wrap; align-items:center; gap:13px; padding:14px 17px; border-color:color-mix(in srgb,var(--accent) 38%,var(--border)); background:linear-gradient(110deg,var(--accent-wash),transparent 62%),var(--panel) }.demo-icon { width:46px; height:46px; display:grid; place-items:center; background:var(--accent-wash); color:var(--accent); border:1px solid var(--border); border-radius:9px }.demo-copy { flex:1; min-width:200px }.demo-copy h2 { margin-bottom:5px }.steps { display:flex; flex-wrap:wrap; gap:9px; color:var(--muted) }.steps div { display:flex; align-items:center; gap:5px; font-size:11px }.steps .completed { color:var(--low) }.steps .running { color:var(--accent) }.steps .running .dot { animation:pulse 2.1s infinite }
.metrics { display:grid; grid-template-columns:repeat(4,minmax(0,1fr)); gap:13px }.metric { min-width:0; padding:15px 16px; display:grid; gap:10px; border-top-color:color-mix(in srgb,var(--metric-color) 45%,var(--border)) }.metric-header { display:flex; align-items:center; justify-content:space-between; font-size:12px; color:var(--muted); gap:7px }.metric-header svg { color:var(--metric-color); flex:none }.metric strong { font-size:clamp(21px,2.8vw,33px); font-weight:650; letter-spacing:-.055em }.metric small { font-size:10px; color:var(--subtle); white-space:nowrap; overflow:hidden; text-overflow:ellipsis }
.chart-grid { display:grid; grid-template-columns:1.08fr 1.26fr .78fr; gap:13px }.chart-grid.reports-only { grid-template-columns:2fr 1fr }.chart-grid section { min-width:0; overflow:hidden }.chart { height:226px }.compact { min-height:28px; padding:0 7px; font-size:11px }.donut { position:relative; height:182px }.donut-label { display:grid; gap:3px; place-content:center; position:absolute; inset:0; text-align:center; pointer-events:none }.donut-label strong { font-size:23px }.donut-label small { font-size:10px }.legend { display:flex; gap:8px; flex-wrap:wrap; justify-content:center; padding:10px 12px 13px }.legend span { color:var(--muted); display:flex; gap:4px; align-items:center; font-size:10px }.legend .dot,.recent .dot { color:var(--level) }.legend b { color:var(--text) }
.intel-grid { display:grid; grid-template-columns:1.65fr 1fr; gap:13px }.intel-table { min-width:0; overflow:auto }.intel-table h2 { display:flex; align-items:center; gap:7px }.intel-table h2 svg { color:var(--accent) }.intel-table table { margin:0 8px 6px; width:calc(100% - 16px) }.arrow-button { border:0; padding:0; color:var(--muted); background:none }.recent { padding:2px 17px 8px }.recent li { display:grid; grid-template-columns:auto 1fr auto; align-items:center; gap:9px; padding:9px 0; border-bottom:1px solid var(--border); font-size:12px }.recent li:last-child { border:0 }.recent time { font-size:10px }
@media(max-width:1130px) { .chart-grid { grid-template-columns:repeat(2,minmax(0,1fr)) }.spectrum-card { grid-column:1/-1 }.reports-only .spectrum-card { grid-column:auto } }
@media(max-width:735px) { .chart-grid,.chart-grid.reports-only,.intel-grid { grid-template-columns:minmax(0,1fr) }.metrics { grid-template-columns:repeat(2,minmax(0,1fr)) }.radar-view { gap:12px }.metric { padding:10px } }
</style>
