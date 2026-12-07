<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import G6, { type EdgeConfig, type Graph, type IGroup, type IG6GraphEvent, type NodeConfig } from '@antv/g6'
import { ArrowDownLeft, ArrowUpRight, CircleDot, Copy, EyeOff, Focus, Minus, Plus } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import { useInvestigationStore } from '../../stores/useInvestigationStore'
import { useThemeStore } from '../../stores/useThemeStore'
import { positionNewWallets, type Position } from '../../lib/graphLayout'
import { registerGraphShapes } from './graphShapes'
import { tokenColor } from '../../lib/format'

const graphState = useInvestigationStore()
const theme = useThemeStore()
const host = ref<HTMLDivElement>()
const action = ref<{ id: string; x: number; y: number }>()
let graph: Graph | undefined
let observer: ResizeObserver | undefined
let hullLabels: IGroup | undefined
let lastEpoch = -1
const positions = new Map<string, Position>()
const communityColors = ['#38BDF8', '#818CF8', '#2DD4BF', '#D18AF4', '#FBBF24']

function capture() {
  for (const node of graph?.getNodes() ?? []) {
    const { id, x, y } = node.getModel()
    if (id && typeof x === 'number' && typeof y === 'number') positions.set(id, { x, y })
  }
}
function drawHulls() {
  if (!graph) return
  graph.removeHulls()
  hullLabels?.remove()
  hullLabels = undefined
  if (!graphState.showHulls) return
  const root = graph.get('group') as IGroup
  hullLabels = root.addGroup({ name: 'community-labels', capture: false })
  const groups = new Map<number, string[]>()
  for (const node of graphState.visibleNodes) {
    if (node.communityId == null) continue
    const members = groups.get(node.communityId) ?? []
    members.push(node.id)
    groups.set(node.communityId, members)
  }
  for (const [id, members] of groups) {
    if (members.length < 2) continue
    const color = communityColors[Math.abs(id) % communityColors.length]
    graph.createHull({ id: 'community-' + id, type: 'round-convex', padding: 18, members,
      style: { fill: color + (theme.isDark ? '14' : '15'), stroke: color + '71' } })
    const points = members.map(member => positions.get(member)).filter((point): point is Position => !!point)
    if (!points.length) continue
    const left = Math.min(...points.map(point => point.x))
    const top = Math.min(...points.map(point => point.y))
    hullLabels.addShape('text', { name: 'community-label', capture: false, attrs: { x: left - 16, y: top - 41,
      text: '团伙社群 #' + id, fontSize: 11, fill: tokenColor('accent'), stroke: tokenColor('canvas'), lineWidth: 3,
      fontFamily: 'Consolas, Microsoft YaHei, sans-serif' } })
  }
}
function redraw() {
  if (!graph || !host.value) return
  const first = lastEpoch !== graphState.epoch
  if (first) { positions.clear(); action.value = undefined; lastEpoch = graphState.epoch }
  else capture()
  positionNewWallets(graphState.nodes, graphState.edges, positions, graphState.center)
  const accent = tokenColor('accent')
  const highlighted = new Set(graphState.highlighted)
  const wallets = new Map(graphState.nodes.map(wallet => [wallet.id, wallet]))
  const active = graphState.selection?.address
  const nodes: NodeConfig[] = graphState.visibleNodes.map(wallet => {
    const point = positions.get(wallet.id) ?? { x: 0, y: 0 }
    return { id: wallet.id, ...point, fx: point.x, fy: point.y, type: 'prism-wallet',
      walletAddress: wallet.address, tags: wallet.tags, size: 22 + 43 * Math.sqrt(Math.max(0, wallet.pageRank)),
      selected: wallet.id === active, hub: wallet.pageRank >= .67, tone: tokenColor(wallet.riskLevel.toLowerCase()),
      ink: tokenColor('text'), background: tokenColor('panel') }
  })
  let moving = 0
  const edges: EdgeConfig[] = graphState.visibleEdges.map(edge => {
    const bridge = edge.type === 'BRIDGE_LINK'
    const high = [wallets.get(edge.source), wallets.get(edge.target)].some(wallet => wallet?.riskLevel === 'HIGH')
    const focused = highlighted.has(edge.id)
    const stroke = focused ? (graphState.cycles.has(edge.id) ? tokenColor('medium') : accent)
      : bridge ? '#22D3EE' : high ? tokenColor('high') + '9c' : tokenColor('grid').startsWith('#') ? tokenColor('grid') : (theme.isDark ? '#52729B' : '#829DB9')
    return { id: edge.id, source: edge.source, target: edge.target, type: edge.source === edge.target ? 'loop' : bridge ? 'quadratic' : 'prism-flow',
      curveOffset: bridge ? 34 : undefined, flowColor: focused ? accent : tokenColor('high'),
      motion: !bridge && (edge.id === graphState.hoverEdge || (high && moving++ < 24)),
      style: { stroke, lineWidth: focused ? 3.1 : bridge ? 1.9 : Math.min(4.1, 1 + Math.log10(1 + Math.max(0, edge.amount)) * .37),
        lineDash: bridge ? [7, 5] : undefined, endArrow: { path: G6.Arrow.triangle(5, 7, 0), fill: stroke } } }
  })
  graph.removeHulls()
  graph.changeData({ nodes, edges }, false)
  for (const edge of graph.getEdges()) {
    if (highlighted.has(edge.getID())) edge.toFront()
  }
  if (first && nodes.length) {
    graph.changeSize(Math.max(1, host.value.clientWidth), Math.max(1, host.value.clientHeight))
    fit()
  }
  drawHulls()
  updateActions()
}
function updateActions() {
  if (!graph || !action.value) return
  const position = positions.get(action.value.id)
  if (!position) return
  const { x, y } = graph.getCanvasByPoint(position.x, position.y)
  action.value = { ...action.value, x, y }
}
function selectNode(event: IG6GraphEvent) {
  const id = event.item?.getID()
  if (!id) return
  action.value = { id, x: event.canvasX, y: event.canvasY }
  void graphState.inspect(id)
}
function selectEdge(event: IG6GraphEvent) {
  const item = graphState.edges.find(edge => edge.id === event.item?.getID())
  if (item) { action.value = undefined; void graphState.inspect(item.source, item.txHash, item) }
}
function zoom(ratio: number) {
  if (graph && host.value) graph.zoom(ratio, { x: host.value.clientWidth / 2, y: host.value.clientHeight / 2 })
}
function fit() {
  if (!graph || !graphState.visibleNodes.length) return
  graph.fitView([149, 65, 133, 65], { direction: 'both', ratioRule: 'min' })
  if (graph.getZoom() > 1.35) graph.zoomTo(1.35, { x: graph.getWidth() / 2, y: graph.getHeight() / 2 })
}
function hide(id: string) { graphState.hidden.push(id); action.value = undefined }
async function copy(id: string) {
  try { await navigator.clipboard.writeText(id); ElMessage.success('地址已复制') }
  catch { ElMessage.error('无法访问剪贴板') }
}
function getPositions() { capture(); return Object.fromEntries(positions) }
defineExpose({ getPositions, fit })
onMounted(async () => {
  if (!host.value) return
  registerGraphShapes()
  graph = new G6.Graph({ container: host.value, width: Math.max(1, host.value.clientWidth), height: Math.max(1, host.value.clientHeight),
    renderer: 'canvas', animate: false, minZoom: .13, maxZoom: 2.5,
    modes: { default: ['drag-canvas', 'zoom-canvas', 'drag-node'] },
    defaultNode: { type: 'prism-wallet' }, linkCenter: false })
  graph.on('node:click', selectNode)
  graph.on('edge:click', selectEdge)
  graph.on('canvas:click', () => { action.value = undefined })
  graph.on('viewportchange', updateActions)
  graph.on('node:dragend', () => { capture(); drawHulls(); updateActions() })
  observer = new ResizeObserver(() => {
    if (host.value && host.value.clientWidth && host.value.clientHeight) {
      graph?.changeSize(host.value.clientWidth, host.value.clientHeight)
      updateActions()
    }
  })
  observer.observe(host.value)
  await nextTick()
  redraw()
})
watch(() => [graphState.visibleNodes, graphState.visibleEdges, graphState.highlighted, graphState.selection?.address,
  graphState.epoch, theme.theme], redraw, { flush: 'post' })
watch(() => graphState.showHulls, drawHulls)
onBeforeUnmount(() => { observer?.disconnect(); graph?.destroy(); graph = undefined })
</script>

<template>
  <div class="arkham" aria-label="交互资金图谱">
    <div ref="host" class="graph-host"></div>
    <div v-if="graphState.nodes.length" class="viewport-controls">
      <button class="icon-button" title="放大" aria-label="放大" @click="zoom(1.2)"><Plus :size="16" /></button>
      <button class="icon-button" title="缩小" aria-label="缩小" @click="zoom(1/1.2)"><Minus :size="16" /></button>
      <button class="icon-button" title="适应画布" aria-label="适应画布" @click="fit"><Focus :size="16" /></button>
    </div>
    <div v-if="action && graphState.visibleNodes.some(wallet => wallet.id === action?.id)" :key="action.id" class="node-actions"
      :style="{ left: action.x + 'px', top: action.y + 'px' }" aria-label="节点操作">
      <button v-permission="'graph:expand'" class="icon-button" title="+1跳上游" aria-label="+1跳上游" :disabled="graphState.busy" @click="graphState.grow(action.id, 'IN')"><ArrowDownLeft :size="15" /></button>
      <button v-permission="'graph:expand'" class="icon-button" title="+1跳下游" aria-label="+1跳下游" :disabled="graphState.busy" @click="graphState.grow(action.id, 'OUT')"><ArrowUpRight :size="15" /></button>
      <button v-permission="'graph:cycle:highlight'" class="icon-button" title="高亮资金闭环" aria-label="高亮资金闭环" :class="{ active: graphState.showCycles }" @click="graphState.showCycles = !graphState.showCycles"><CircleDot :size="15" /></button>
      <button class="icon-button" title="隐藏节点" aria-label="隐藏节点" @click="hide(action.id)"><EyeOff :size="15" /></button>
      <button class="icon-button" title="复制地址" aria-label="复制地址" @click="copy(action.id)"><Copy :size="14" /></button>
    </div>
  </div>
</template>
<style scoped>
.arkham,.graph-host { position:absolute; inset:0; overflow:hidden }.graph-host { touch-action:none }
.viewport-controls { position:absolute; left:13px; bottom:103px; display:grid; gap:4px; z-index:2 }.viewport-controls button,.node-actions button { background:var(--panel); box-shadow:var(--shadow) }
.node-actions { position:absolute; width:0; height:0; z-index:5 }.node-actions button { position:absolute; width:31px; min-height:31px; border-radius:50%; transform:translate(-50%,-50%) }.node-actions button:nth-child(1){left:-57px;top:-34px}.node-actions button:nth-child(2){left:-24px;top:-62px}.node-actions button:nth-child(3){left:20px;top:-64px}.node-actions button:nth-child(4){left:55px;top:-40px}.node-actions button:nth-child(5){left:65px;top:3px}
</style>
