<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ArrowDown, ArrowUp, CornerDownLeft, FolderOpen, Hash, Search, Tags, Wallet, X } from 'lucide-vue-next'
import { omni } from '../../api/prism'
import type { SearchResults } from '../../api/models'
import { dateTime, errorMessage, riskNames } from '../../lib/format'

type Target = { kind: 'wallet' | 'transaction' | 'case'; value: string }
type Option = Target & { key: string; name: string; detail: string }
const emit = defineEmits<{ close: []; choose: [target: Target] }>()
const input = ref<HTMLInputElement>()
const query = ref('')
const results = ref<SearchResults>()
const waiting = ref(false)
const error = ref('')
const index = ref(0)
let timer: number | undefined
let request: AbortController | undefined
const groups = computed(() => {
  const data = results.value
  if (!data) return []
  return [
    { title: '钱包地址', icon: Wallet, rows: data.addresses.map(x => ({ key: x.address, name: x.address,
      detail: x.chain + ' · ' + riskNames[x.riskLevel], kind: 'wallet' as const, value: x.address })) },
    { title: '交易哈希', icon: Hash, rows: data.transactions.map(x => ({ key: x.txHash, name: x.txHash,
      detail: x.chain + ' · ' + dateTime(x.timestamp), kind: 'transaction' as const, value: x.txHash })) },
    { title: '标签备注', icon: Tags, rows: data.labels.map(x => ({ key: String(x.id), name: x.note || x.tagName || x.tagCode || x.targetValue,
      detail: x.targetValue, kind: x.targetType === 'ADDRESS' ? 'wallet' as const : 'transaction' as const, value: x.targetValue })) },
    { title: '案件线索', icon: FolderOpen, rows: data.cases.map(x => ({ key: x.caseNo, name: x.title,
      detail: x.caseNo, kind: 'case' as const, value: x.caseNo })) },
  ].filter(group => group.rows.length)
})
const flat = computed(() => groups.value.flatMap<Option>(group => group.rows))
watch(query, value => {
  clearTimeout(timer)
  request?.abort()
  results.value = undefined
  error.value = ''
  index.value = 0
  waiting.value = !!value.trim()
  if (!value.trim()) return
  timer = window.setTimeout(async () => {
    const current = new AbortController()
    request = current
    try {
      const data = await omni(value.trim(), current.signal)
      if (!current.signal.aborted) results.value = data
    } catch (failure) {
      if (!current.signal.aborted) error.value = errorMessage(failure)
    } finally { if (!current.signal.aborted) waiting.value = false }
  }, 220)
})
async function move(delta: number) {
  if (!flat.value.length) return
  index.value = (index.value + delta + flat.value.length) % flat.value.length
  await nextTick()
  document.getElementById('omni-option-' + index.value)?.scrollIntoView({ block: 'nearest' })
}
function choose(option = flat.value[index.value]) {
  if (option) emit('choose', { kind: option.kind, value: option.value })
}
onMounted(() => input.value?.focus())
onBeforeUnmount(() => { clearTimeout(timer); request?.abort() })
</script>

<template>
  <Teleport to="body">
    <div class="omni-backdrop" @click.self="emit('close')" @keydown.esc.stop="emit('close')">
      <section class="omni panel" role="dialog" aria-modal="true" aria-label="全局搜索" @keydown.down.prevent="move(1)" @keydown.up.prevent="move(-1)" @keydown.enter.prevent="choose()">
        <div class="omni-input"><Search :size="20" /><input ref="input" v-model="query" role="combobox" aria-label="搜索地址、交易、标签或案件" :aria-expanded="!!flat.length" aria-controls="omni-results" :aria-activedescendant="flat.length ? 'omni-option-' + index : undefined" placeholder="搜索钱包地址、交易哈希、标签或案件" maxlength="200" autocomplete="off"><button type="button" class="icon-button" aria-label="关闭搜索" @click="emit('close')"><X :size="16" /></button></div>
        <div id="omni-results" class="results" role="listbox" aria-label="搜索结果">
          <p v-if="error" class="empty error-text">{{ error }}</p>
          <p v-else-if="waiting" class="empty">正在检索…</p>
          <p v-else-if="query && !flat.length" class="empty">没有匹配项</p>
          <p v-else-if="!query" class="empty">输入地址前缀或其他关键词开始搜索</p>
          <div v-for="group in groups" :key="group.title" role="group" :aria-label="group.title">
            <h3>{{ group.title }}</h3>
            <button v-for="row in group.rows" :id="'omni-option-' + flat.indexOf(row)" :key="row.key" type="button" role="option" :aria-selected="index === flat.indexOf(row)" :class="{ active: index === flat.indexOf(row) }" @mouseenter="index = flat.indexOf(row)" @click="choose(row)">
              <component :is="group.icon" :size="16" /><span><b class="mono">{{ row.name }}</b><small>{{ row.detail }}</small></span><CornerDownLeft :size="14" />
            </button>
          </div>
        </div>
        <div class="keys muted"><ArrowUp :size="12" /><ArrowDown :size="12" /> 导航 <CornerDownLeft :size="12" /> 打开 <kbd>Esc</kbd> 关闭</div>
      </section>
    </div>
  </Teleport>
</template>
<style scoped>
.omni-backdrop { position:fixed; z-index:120; inset:0; display:grid; justify-items:center; align-items:start; padding:13vh 14px 0; background:#0409129c; backdrop-filter:blur(4px) }
.omni { width:min(650px,100%); box-shadow:var(--shadow); overflow:hidden }
.omni-input { display:flex; align-items:center; padding:13px 16px; gap:12px; color:var(--accent); border-bottom:1px solid var(--border) }
.omni-input input { flex:1; min-width:0; background:none; color:var(--text); border:0; outline:0; padding:10px 0 }
.results { max-height:min(58vh,530px); overflow:auto; padding:6px 8px }
.results h3 { padding:11px 10px 6px; color:var(--muted); font-size:11px }
.results button { display:flex; align-items:center; width:100%; min-width:0; gap:11px; padding:8px 10px; text-align:left; background:none; border:1px solid transparent; border-radius:6px; color:var(--muted) }
.results button.active { color:var(--accent); border-color:var(--border); background:var(--accent-wash) }
.results button span { flex:1; display:grid; min-width:0; gap:3px }
.results button b,.results button small { overflow:hidden; text-overflow:ellipsis; white-space:nowrap }
.results button b { color:var(--text); font-size:12px }.results button small { font-size:11px }
.keys { display:flex; align-items:center; gap:7px; padding:10px 16px; border-top:1px solid var(--border); font-size:11px }
.keys svg:nth-child(3),.keys kbd { margin-left:10px }
</style>
