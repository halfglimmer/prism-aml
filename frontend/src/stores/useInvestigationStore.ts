import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { annotate, deleteAnnotation, dossier, expand, omni } from '../api/prism'
import type { AnnotationInput, Community, Direction, Dossier, Edge, TransactionHit, Wallet } from '../api/models'
import { errorMessage } from '../lib/format'
import { useAuthStore } from './useAuthStore'

export const useInvestigationStore = defineStore('investigation', () => {
  const auth = useAuthStore()
  const nodes = ref<Wallet[]>([])
  const edges = ref<Edge[]>([])
  const communities = ref<Community[]>([])
  const center = ref('')
  const selection = ref<{ address: string; txHash: string | null; edge?: Edge }>()
  const details = ref<Dossier>()
  const error = ref('')
  const detailError = ref('')
  const busy = ref(false)
  const detailBusy = ref(false)
  const epoch = ref(0)
  const hops = ref(2)
  const direction = ref<Direction>('BOTH')
  const minAmount = ref(0)
  const timeRange = ref<[number, number]>([0, 0])
  const onlyRisk = ref(false)
  const showCycles = ref(false)
  const showHulls = ref(true)
  const hidden = ref<string[]>([])
  const hoverEdge = ref('')
  const focusedPeer = ref('')
  let tracing: AbortController | undefined
  let inspecting: AbortController | undefined

  const walletIndex = computed(() => new Map(nodes.value.map(wallet => [wallet.id, wallet])))
  const bounds = computed<[number, number]>(() => {
    if (!edges.value.length) return [0, 0]
    return edges.value.reduce<[number, number]>(([start, end], edge) =>
      [Math.min(start, edge.timestamp), Math.max(end, edge.timestamp)], [Infinity, -Infinity])
  })
  const visibleEdges = computed(() => {
    const excluded = new Set(hidden.value)
    const [start, end] = timeRange.value
    return edges.value.filter(edge => !excluded.has(edge.source) && !excluded.has(edge.target) &&
      (!end || (edge.timestamp >= start && edge.timestamp <= end)) &&
      (edge.type === 'BRIDGE_LINK' || edge.amount >= minAmount.value) &&
      (!onlyRisk.value || [edge.source, edge.target].some(id => {
        const level = walletIndex.value.get(id)?.riskLevel
        return level === 'HIGH' || level === 'MEDIUM'
      })))
  })
  const visibleNodes = computed(() => {
    const endpoints = new Set(visibleEdges.value.flatMap(edge => [edge.source, edge.target]))
    const unfiltered = !onlyRisk.value && minAmount.value === 0 && timeRange.value.every((value, index) => value === bounds.value[index])
    return nodes.value.filter(wallet => !hidden.value.includes(wallet.id) &&
      (unfiltered || wallet.id === center.value || endpoints.has(wallet.id)))
  })
  const cycles = computed(() => {
    const result = new Set<string>()
    if (!showCycles.value) return result
    const outgoing = new Map<string, Edge[]>()
    for (const edge of visibleEdges.value) {
      if (edge.type !== 'TRANSFER') continue
      const list = outgoing.get(edge.source) ?? []
      list.push(edge)
      outgoing.set(edge.source, list)
    }
    for (const first of visibleEdges.value) {
      if (first.type !== 'TRANSFER' || first.source === first.target) continue
      for (const second of outgoing.get(first.target) ?? []) {
        if (second.timestamp <= first.timestamp || second.target === first.target) continue
        if (second.target === first.source) { result.add(first.id); result.add(second.id); continue }
        for (const last of outgoing.get(second.target) ?? []) {
          if (last.target === first.source && last.timestamp > second.timestamp) {
            result.add(first.id); result.add(second.id); result.add(last.id)
          }
        }
      }
    }
    return result
  })
  const selectedEdge = computed(() => {
    const picked = selection.value
    if (!picked) return undefined
    return picked.edge || (picked.txHash
      ? edges.value.find(edge => edge.txHash === picked.txHash) ?? details.value?.recentTransactions.find(edge => edge.txHash === picked.txHash)
      : undefined)
  })
  const highlighted = computed(() => {
    const address = selection.value?.address
    return visibleEdges.value.filter(edge => cycles.value.has(edge.id) || edge.id === hoverEdge.value ||
      edge.id === selectedEdge.value?.id || (focusedPeer.value && address &&
        ((edge.source === address && edge.target === focusedPeer.value) || (edge.target === address && edge.source === focusedPeer.value))))
      .map(edge => edge.id)
  })

  function merge<T, K>(base: T[], added: T[], key: (value: T) => K) {
    return [...new Map([...base, ...added].map(value => [key(value), value])).values()]
  }
  function syncWallet(wallet: Wallet) {
    if (walletIndex.value.has(wallet.id)) nodes.value = merge(nodes.value, [wallet], item => item.id)
  }
  async function inspect(address: string, txHash: string | null = null, edge?: Edge, refresh = false) {
    if (!auth.can('graph:dossier:view')) return
    inspecting?.abort()
    const request = new AbortController()
    inspecting = request
    selection.value = { address, txHash, edge }
    if (!refresh) { focusedPeer.value = ''; hoverEdge.value = ''; details.value = undefined }
    detailBusy.value = true
    detailError.value = ''
    try {
      const data = await dossier(address, request.signal)
      if (inspecting !== request) return
      details.value = data
      syncWallet(data.wallet)
    } catch (failure) {
      if (!request.signal.aborted) detailError.value = errorMessage(failure)
    } finally {
      if (inspecting === request) detailBusy.value = false
    }
  }
  function closeInspector() {
    inspecting?.abort()
    inspecting = undefined
    selection.value = undefined
    details.value = undefined
    focusedPeer.value = ''
    hoverEdge.value = ''
  }
  function reset() {
    tracing?.abort()
    tracing = undefined
    closeInspector()
    nodes.value = []
    edges.value = []
    communities.value = []
    hidden.value = []
    center.value = ''
    error.value = ''
    busy.value = false
    timeRange.value = [0, 0]
    minAmount.value = 0
    onlyRisk.value = false
    showCycles.value = false
    showHulls.value = true
    epoch.value++
  }
  async function trace(value: string, forceTransaction = false) {
    if (!value.trim() || !auth.can('graph:expand')) return
    tracing?.abort()
    const request = new AbortController()
    tracing = request
    busy.value = true
    error.value = ''
    try {
      let address = value.trim()
      let transaction: TransactionHit | undefined
      if (forceTransaction || /^(0x)?[0-9a-f]{64}$/i.test(address)) {
        const search = await omni(address, request.signal)
        const tx = search.transactions.find(hit => hit.txHash.toLowerCase() === address.toLowerCase())
        if (!tx) throw new Error('未找到该交易哈希')
        address = tx.fromAddress
        transaction = tx
      }
      const data = await expand({ centerAddress: address, direction: transaction ? 'BOTH' : direction.value,
        hops: hops.value, minAmount: 0, startTime: null, endTime: null, existingNodeIds: [] }, request.signal)
      if (transaction && !data.edges.some(edge => edge.txHash === transaction?.txHash)) {
        const transfer = await expand({ centerAddress: address, direction: 'OUT', hops: 1, minAmount: 0,
          startTime: transaction.timestamp, endTime: transaction.timestamp, existingNodeIds: [] }, request.signal)
        data.nodes = merge(data.nodes, transfer.nodes, wallet => wallet.id)
        data.edges = merge(data.edges, transfer.edges, edge => edge.id)
        data.communities = merge(data.communities, transfer.communities, community => community.communityId)
      }
      if (tracing !== request) return
      if (!data.nodes.length) throw new Error('未找到该钱包地址')
      closeInspector()
      center.value = data.nodes.find(wallet => wallet.address.toLowerCase() === address.toLowerCase())?.id ?? address
      nodes.value = data.nodes
      edges.value = data.edges
      communities.value = data.communities
      hidden.value = []
      timeRange.value = bounds.value
      epoch.value++
      await inspect(center.value, transaction?.txHash ?? null)
    } catch (failure) {
      if (!request.signal.aborted) error.value = errorMessage(failure)
    } finally {
      if (tracing === request) busy.value = false
    }
  }
  async function grow(address: string, movement: Direction) {
    if (busy.value || !auth.can('graph:expand')) return
    const request = new AbortController()
    const previousBounds = bounds.value
    const previousRange = timeRange.value
    tracing = request
    busy.value = true
    error.value = ''
    try {
      const data = await expand({ centerAddress: address, direction: movement, hops: 1,
        minAmount: minAmount.value,
        startTime: previousRange[0] > previousBounds[0] ? previousRange[0] : null,
        endTime: previousRange[1] < previousBounds[1] ? previousRange[1] : null,
        existingNodeIds: nodes.value.map(wallet => wallet.id) }, request.signal)
      if (tracing !== request) return
      nodes.value = merge(nodes.value, data.nodes, wallet => wallet.id)
      edges.value = merge(edges.value, data.edges, edge => edge.id)
      communities.value = merge(communities.value, data.communities, community => community.communityId)
      timeRange.value = [previousRange[0] === previousBounds[0] ? bounds.value[0] : previousRange[0],
        previousRange[1] === previousBounds[1] ? bounds.value[1] : previousRange[1]]
    } catch (failure) {
      if (!request.signal.aborted) error.value = errorMessage(failure)
    } finally {
      if (tracing === request) busy.value = false
    }
  }
  function refresh() {
    const picked = selection.value
    if (picked) return inspect(picked.address, picked.txHash, picked.edge, true)
  }
  async function saveAnnotation(input: AnnotationInput) {
    const annotation = await annotate(input)
    if (input.targetType === 'TRANSACTION') {
      const edge = edges.value.find(item => item.txHash === input.targetValue)
      if (edge && annotation.tagCode && !edge.tags.includes(annotation.tagCode)) edge.tags.push(annotation.tagCode)
    }
    await refresh()
    return annotation
  }
  async function removeAnnotation(id: number) {
    await deleteAnnotation(id)
    await refresh()
  }
  return { nodes, edges, communities, center, selection, selectedEdge, details, error, detailError, busy, detailBusy,
    epoch, hops, direction, minAmount, timeRange, bounds, onlyRisk, showCycles, showHulls, hidden, hoverEdge,
    focusedPeer, visibleNodes, visibleEdges, cycles, highlighted, trace, inspect, closeInspector, grow,
    reset, refresh, saveAnnotation, removeAnnotation }
})
