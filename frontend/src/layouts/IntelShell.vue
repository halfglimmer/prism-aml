<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Activity, ArrowUpRight, Bell, ChevronDown, Database, GitFork, LogOut, Moon, Radar, Search, ShieldAlert, SlidersHorizontal, Sun, X } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import PrismLogo from '../components/common/PrismLogo.vue'
import OmniSearchModal from '../components/shell/OmniSearchModal.vue'
import LiveAlertDrawer from '../components/shell/LiveAlertDrawer.vue'
import { useAuthStore } from '../stores/useAuthStore'
import { useAlertStore } from '../stores/useAlertStore'
import { useThemeStore } from '../stores/useThemeStore'
import type { Alert } from '../api/models'
import { riskNames, roleNames, scenarioName, shorten } from '../lib/format'

const auth = useAuthStore()
const live = useAlertStore()
const theme = useThemeStore()
const router = useRouter()
const search = ref(false)
const searchButton = ref<HTMLButtonElement>()
const rail = [
  { name: '态势雷达', path: '/radar', code: 'menu:radar', icon: Radar },
  { name: '图谱追踪', path: '/graph', code: 'menu:graph', icon: GitFork },
  { name: '预警与案件', path: '/alerts', code: 'menu:alerts-cases', icon: ShieldAlert },
  { name: '策略与模型', path: '/rules', code: 'menu:rules', icon: SlidersHorizontal },
  { name: '数据与运维', path: '/ops', code: 'menu:ops', icon: Database },
]
async function closeSearch() { search.value = false; await nextTick(); searchButton.value?.focus() }
function keyboard(event: KeyboardEvent) {
  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k' && auth.can('omni:search')) {
    event.preventDefault()
    if (search.value) void closeSearch()
    else search.value = true
  }
}
async function choose(target: { kind: 'wallet' | 'transaction' | 'case'; value: string }) {
  const allowed = target.kind === 'case' ? auth.can('cases:view') : auth.can('graph:expand') && auth.can('menu:graph:explorer')
  if (!allowed) { ElMessage.warning('当前账号没有访问该结果的权限'); return }
  search.value = false
  await router.push(target.kind === 'case'
    ? { name: 'cases', query: { q: target.value } }
    : { name: 'graph', query: { [target.kind === 'wallet' ? 'address' : 'tx']: target.value } })
}
async function trace(alert: Alert) {
  if (!alert.walletAddress) return
  if (live.selected) live.toggleDrawer()
  live.toast = null
  await choose({ kind: 'wallet', value: alert.walletAddress })
}
function updateStatus() { void auth.syncProfile().catch(() => { auth.online = false }) }
let polling: number
onMounted(() => {
  window.addEventListener('keydown', keyboard)
  polling = window.setInterval(updateStatus, 25_000)
})
onBeforeUnmount(() => { window.removeEventListener('keydown', keyboard); clearInterval(polling) })
</script>

<template>
  <div class="shell">
    <header class="topbar">
      <div class="brand-line"><RouterLink :to="auth.defaultPath" aria-label="棱镜 AML 首页"><PrismLogo class="brand-logo" /><PrismLogo class="compact-logo" compact /></RouterLink><span class="online" :class="{ ok: auth.online }" :title="auth.online ? '后端在线' : '后端离线'"><i class="dot"></i><span>{{ auth.online ? '后端在线' : '后端离线' }}</span></span></div>
      <button ref="searchButton" v-permission="'omni:search'" class="omni-trigger" @click="search = true"><Search :size="16" /><span>搜索地址、交易、标签或案件</span><kbd>Ctrl K</kbd></button>
      <div class="top-actions">
        <button v-permission="'alerts:subscribe'" class="live-button" :class="{ connected: live.connection === 'connected', active: live.selected }" :aria-expanded="live.selected" aria-label="实时预警" @click="live.toggleDrawer"><i class="dot" :class="{ 'live-dot': live.connection === 'connected' }"></i><Bell :size="14" /><span>实时预警</span><b v-if="live.unread">{{ live.unread }}</b></button>
        <button class="icon-button theme" :aria-label="theme.isDark ? '切换亮色主题' : '切换暗黑主题'" :title="theme.isDark ? 'Light Explorer' : 'Dark Intel'" @click="theme.toggle"><component :is="theme.isDark ? Sun : Moon" :size="17" /></button>
        <el-dropdown trigger="click" @command="auth.signOut">
          <button class="account" aria-label="账号菜单"><span class="avatar">{{ auth.user?.username.slice(0,2).toUpperCase() }}</span><span v-if="auth.user?.roles[0]" class="role">{{ roleNames[auth.user.roles[0]] }}</span><ChevronDown :size="13" /></button>
          <template #dropdown><el-dropdown-menu><el-dropdown-item disabled>{{ auth.user?.displayName }} · {{ auth.user?.username }}</el-dropdown-item><el-dropdown-item divided command="logout"><LogOut :size="14" />退出登录</el-dropdown-item></el-dropdown-menu></template>
        </el-dropdown>
      </div>
    </header>
    <aside class="rail" aria-label="工作台导航">
      <nav><el-tooltip v-for="item in rail" :key="item.path" placement="right" :content="item.name"><RouterLink v-permission="item.code" class="rail-link" :class="{ 'section-active': $route.path.startsWith(item.path) || (item.path === '/alerts' && $route.path === '/cases') }" :to="item.path" :aria-label="item.name"><component :is="item.icon" :size="21" :stroke-width="1.7" /></RouterLink></el-tooltip></nav>
      <el-tooltip placement="right" :content="auth.online ? '工作台服务在线' : '工作台服务离线'"><span class="rail-health"><Activity :size="19" /></span></el-tooltip>
    </aside>
    <main class="viewport"><RouterView /></main>
    <Transition name="slide"><LiveAlertDrawer v-if="live.selected" @trace="trace" /></Transition>
    <Transition name="slide">
      <article v-if="live.toast && !live.selected" class="intel-toast panel" :class="'risk-' + live.toast.riskLevel" aria-live="polite">
        <span class="risk-pill"><i class="dot"></i>{{ riskNames[live.toast.riskLevel] }}预警</span><button class="toast-close" aria-label="收起预警通知" @click="live.toast = null"><X :size="15" /></button>
        <strong>{{ scenarioName(live.toast.typology) }}</strong><span class="mono small muted">{{ shorten(live.toast.walletAddress) }} · {{ live.toast.alertNo }}</span>
        <button v-if="live.toast.walletAddress" v-permission="'graph:expand'" class="table-button small" @click="trace(live.toast)">图谱穿透研判 <ArrowUpRight :size="13" /></button>
      </article>
    </Transition>
    <OmniSearchModal v-if="search" @close="closeSearch" @choose="choose" />
  </div>
</template>
<style scoped>
.shell { display:grid; grid-template: var(--top-height) minmax(0,1fr) / var(--rail-width) minmax(0,1fr); height:100dvh; overflow:hidden }
.topbar { grid-area:1/1/2/3; display:grid; grid-template-columns:minmax(230px,1fr) minmax(200px,465px) minmax(250px,1fr); gap:12px; align-items:center; padding:0 14px 0 12px; background:var(--shell); border-bottom:1px solid var(--border); z-index:20 }
.brand-line,.top-actions,.account,.online,.live-button { display:flex; align-items:center }.brand-line { gap:10px }.brand-line a { display:flex; align-items:center }.brand-logo { width:150px;height:40px }.compact-logo { display:none }
.online { gap:6px; padding-left:10px; border-left:1px solid var(--border); color:var(--subtle); font-size:11px; white-space:nowrap }.online.ok { color:var(--low) }
.omni-trigger { grid-column:2; min-width:0; padding:0 10px; height:34px; display:flex; align-items:center; gap:9px; color:var(--muted); background:var(--field); border:1px solid var(--border); border-radius:7px; font-size:12px }.omni-trigger:hover { border-color:var(--accent) }.omni-trigger span { flex:1; text-align:left; overflow:hidden; text-overflow:ellipsis; white-space:nowrap }.omni-trigger kbd { white-space:nowrap; padding:2px 5px; background:var(--raised); border:1px solid var(--border); border-radius:4px; font:10px var(--mono) }
.top-actions { grid-column:3; justify-content:flex-end; gap:9px }.live-button { gap:6px; background:var(--raised); border:1px solid var(--border); border-radius:7px; color:var(--muted); padding:0 8px; height:34px; font-size:11px; white-space:nowrap }.live-button.connected .dot { color:var(--low) }.live-button.active,.live-button:hover { color:var(--accent); border-color:var(--accent) }.live-button b { color:var(--high); font:600 11px var(--mono) }
.theme { height:34px; min-height:34px;width:34px }.account { gap:7px; padding:0; border:0; background:none; color:var(--muted); font-size:11px }.avatar { display:grid; place-items:center; width:29px; height:29px; border-radius:7px; border:1px solid var(--border); background:var(--accent-wash); color:var(--accent); font:700 10px var(--mono) }.role { white-space:nowrap }
.rail { display:flex; flex-direction:column; align-items:center; background:var(--shell); border-right:1px solid var(--border); padding:14px 0; justify-content:space-between }.rail nav { display:grid; gap:9px }.rail-link { position:relative; display:grid; place-items:center; width:42px; height:41px; border-radius:8px; color:var(--muted); border:1px solid transparent }.rail-link:hover,.rail-link.section-active { color:var(--accent); background:var(--accent-wash); border-color:var(--border) }.section-active::before { position:absolute; left:-12px; top:9px; bottom:9px; content:''; width:2px; border-radius:3px; background:var(--accent) }.rail-health { color:var(--subtle) }
.viewport { min-height:0; min-width:0; height:100%; overflow:auto; position:relative }
.intel-toast { position:fixed; z-index:44; top:68px; right:14px; display:grid; gap:9px; width:min(310px,calc(100vw - 26px)); padding:13px 15px; box-shadow:var(--shadow); border-left:3px solid var(--level) }.intel-toast .risk-pill { justify-self:start }.intel-toast .table-button { justify-self:start; display:flex; gap:4px; align-items:center }.toast-close { position:absolute; right:9px; top:9px; color:var(--muted); background:none; border:0 }
.slide-enter-active,.slide-leave-active { transition:transform .2s, opacity .2s }.slide-enter-from,.slide-leave-to { transform:translateX(18px); opacity:0 }
@media (max-width:1000px) { .topbar { grid-template-columns:auto minmax(130px,1fr) auto }.online span,.role { display:none } }
@media (max-width:640px) { .topbar { gap:7px; padding-inline:8px }.brand-logo,.live-button>span,.live-button>svg { display:none }.compact-logo { display:block; width:36px;height:36px }.brand-line { gap:3px }.online { padding-left:4px }.top-actions { gap:5px }.shell { --rail-width:45px }.rail-link { width:35px }.section-active::before { left:-6px }.omni-trigger kbd { display:none } }
</style>
