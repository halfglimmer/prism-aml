<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { Activity, ArrowUpRight, Database, FolderOpen, ShieldAlert, SlidersHorizontal } from 'lucide-vue-next'
import { alerts, batches, cases, rules } from '../api/prism'
import type { Alert, CaseHit } from '../api/models'
import { dateTime, errorMessage, number, riskNames, scenarioName, shorten, statusNames } from '../lib/format'
import { useAuthStore } from '../stores/useAuthStore'

const props = defineProps<{ domain: 'alerts' | 'cases' | 'rules' | 'ops' | 'access' }>()
const auth = useAuthStore()
const route = useRoute()
const workspaces = {
  alerts: { title: '预警中心', icon: ShieldAlert },
  cases: { title: '案件线索', icon: FolderOpen },
  rules: { title: '策略与模型', icon: SlidersHorizontal },
  ops: { title: '数据与运维', icon: Database },
  access: { title: '工作台权限', icon: ShieldAlert },
}
const current = computed(() => workspaces[props.domain])
const alertRows = ref<Alert[]>([])
const caseRows = ref<CaseHit[]>([])
const ruleRows = ref<Awaited<ReturnType<typeof rules>>['records']>([])
const batchRows = ref<Awaited<ReturnType<typeof batches>>['records']>([])
const pending = ref(false)
const failure = ref('')
let generation = 0
async function load() {
  const next = ++generation
  pending.value = true
  failure.value = ''
  try {
    if (props.domain === 'alerts' && auth.can('alerts:history:view')) {
      const page = await alerts({ size: 15 })
      if (next === generation) alertRows.value = page.records
    }
    if (props.domain === 'cases' && auth.can('cases:view')) {
      const page = await cases(typeof route.query.q === 'string' ? route.query.q : undefined)
      if (next === generation) caseRows.value = page.records
    }
    if (props.domain === 'rules' && auth.can('menu:rules:studio')) {
      const page = await rules()
      if (next === generation) ruleRows.value = page.records
    }
    if (props.domain === 'ops' && auth.can('menu:ops:pipeline')) {
      const page = await batches()
      if (next === generation) batchRows.value = page.records
    }
  } catch (error) { if (next === generation) failure.value = errorMessage(error) }
  finally { if (next === generation) pending.value = false }
}
watch(() => [props.domain, route.query.q], load, { immediate: true })
</script>

<template>
  <div class="domain">
    <header><div><div class="eyebrow"><component :is="current.icon" :size="15" /> PRISM AML</div><h1>{{ current.title }}</h1></div><button v-if="domain !== 'access'" class="app-button" :disabled="pending" @click="load"><Activity :size="14" />刷新数据</button></header>
    <nav v-if="domain === 'alerts' || domain === 'cases'" aria-label="预警与案件">
      <RouterLink v-permission="'alerts:history:view'" to="/alerts" class="app-button">预警记录</RouterLink><RouterLink v-permission="'cases:view'" to="/cases" class="app-button">案件线索</RouterLink>
    </nav>
    <p v-if="failure" class="error-text" role="alert">{{ failure }}</p>
    <section class="panel domain-table">
      <div v-if="pending" class="empty" role="status">正在读取最新数据…</div>
      <template v-else-if="domain === 'alerts'"><div v-if="!alertRows.length" class="empty">暂无可查看的预警</div>
        <table v-else class="data-table"><thead><tr><th>预警编号</th><th>洗钱手法</th><th>风险</th><th>钱包</th><th>状态</th><th>时间</th></tr></thead><tbody><tr v-for="item in alertRows" :key="item.id"><td class="mono">{{ item.alertNo }}</td><td>{{ scenarioName(item.typology) }}</td><td><span class="risk-pill" :class="'risk-' + item.riskLevel">{{ riskNames[item.riskLevel] }}</span></td><td><RouterLink v-if="item.walletAddress && auth.can('graph:expand')" v-permission="'graph:expand'" class="table-button mono" :to="{ name:'graph', query:{ address:item.walletAddress } }">{{ shorten(item.walletAddress) }} <ArrowUpRight :size="11" /></RouterLink><code v-else>{{ shorten(item.walletAddress) }}</code></td><td>{{ statusNames[item.status] ?? item.status }}</td><td class="mono">{{ dateTime(item.createdAt) }}</td></tr></tbody></table>
      </template>
      <template v-else-if="domain === 'cases'"><div v-if="!caseRows.length" class="empty">暂无匹配的案件线索</div><table v-else class="data-table"><thead><tr><th>案件编号</th><th>标题</th><th>手法</th><th>状态</th></tr></thead><tbody><tr v-for="item in caseRows" :key="item.caseNo"><td class="mono">{{ item.caseNo }}</td><td>{{ item.title }}</td><td>{{ scenarioName(item.typology) }}</td><td>{{ statusNames[item.status] ?? item.status }}</td></tr></tbody></table></template>
      <template v-else-if="domain === 'rules'"><div v-if="!ruleRows.length" class="empty">暂无可查看的规则</div><table v-else class="data-table"><thead><tr><th>规则编号</th><th>名称</th><th>优先级</th><th>权重</th><th>状态</th></tr></thead><tbody><tr v-for="item in ruleRows" :key="item.id"><td class="mono">{{ item.ruleCode }}</td><td>{{ item.ruleName }}</td><td class="mono">{{ item.priority }}</td><td class="mono">{{ number(item.weight,4) }}</td><td>{{ item.enabled ? '启用' : '停用' }}</td></tr></tbody></table></template>
      <template v-else-if="domain === 'ops'"><div v-if="!batchRows.length" class="empty">暂无可查看的导入批次</div><table v-else class="data-table"><thead><tr><th>批次编号</th><th>来源</th><th>状态</th><th>导入成功 / 总数</th><th>创建时间</th></tr></thead><tbody><tr v-for="item in batchRows" :key="item.batchId"><td class="mono">{{ item.batchId }}</td><td>{{ item.sourceType }}</td><td>{{ statusNames[item.status] ?? item.status }}</td><td class="mono">{{ item.qualityReport?.successCount ?? '—' }} / {{ item.qualityReport?.totalCount ?? '—' }}</td><td class="mono">{{ dateTime(item.createdAt) }}</td></tr></tbody></table></template>
      <p v-else class="empty">当前账号没有工作台页面的访问权限。</p>
    </section>
  </div>
</template>
<style scoped>
.domain { display:grid; gap:17px; padding:29px clamp(13px,3vw,33px); max-width:1450px; margin:auto }.domain header { display:flex; justify-content:space-between; align-items:end; gap:10px }.eyebrow { display:flex; align-items:center; gap:6px; margin-bottom:7px }.domain nav { display:flex; gap:6px }.router-link-exact-active { color:var(--accent); border-color:var(--accent) }.domain-table { overflow:auto; padding:4px 8px }.domain-table svg { vertical-align:middle }
</style>
