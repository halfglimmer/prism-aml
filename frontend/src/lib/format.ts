import type { RiskLevel, Role } from '../api/models'

export const scenarios = [
  { code: 'FAN_OUT_SPRAY', name: '花洒分流', tags: ['MONEY_MULE'] },
  { code: 'HIGH_FREQ_TURNOVER', name: '高频跑分', tags: ['GAMBLING_POOL'] },
  { code: 'MIXER_INTERACTION', name: '混币器', tags: ['MIXER_SERVICE'] },
  { code: 'DEFI_NFT_ANOMALY', name: 'DeFi / NFT 异常', tags: ['UNREGULATED_DEFI', 'NFT_WASH'] },
  { code: 'PEEL_CHAIN_RELAY', name: '剥离链', tags: ['P2P_RELAY'] },
  { code: 'OTC_CLUSTER_SETTLE', name: 'OTC 团伙', tags: ['OTC_DESK'] },
  { code: 'PRIVACY_COIN_EXIT', name: '匿名币网关', tags: ['PRIVACY_GATEWAY'] },
  { code: 'CROSS_CHAIN_HOPPING', name: '跨链跳转', tags: ['CROSS_CHAIN_BRIDGE'] },
  { code: 'CYCLIC_WASH_TRADING', name: '循环对敲', tags: ['WASH_TRADING'] },
] as const
export const roleNames: Record<Role, string> = { ANALYST: '风控分析员', RISK_ADMIN: '风控管理员', SYS_ADMIN: '系统管理员' }
export const riskNames: Record<RiskLevel, string> = { HIGH: '高危', MEDIUM: '中危', LOW: '低危' }
export const statusNames: Record<string, string> = {
  PENDING: '待处理', CONFIRMED: '已核实', FALSE_POSITIVE: '误报', ESCALATED: '已升级',
  CLOSED: '已关闭', OPEN: '待跟进', INVESTIGATING: '研判中', RUNNING: '处理中', SUCCEEDED: '成功', FAILED: '失败',
}
const tagNames: Record<string, string> = {
  MONEY_MULE: '钱骡账户', GAMBLING_POOL: '跑分池', MIXER_SERVICE: '混币器',
  UNREGULATED_DEFI: 'DeFi 合约', NFT_WASH: 'NFT 异常', P2P_RELAY: '剥离链中转',
  OTC_DESK: 'OTC 承兑', PRIVACY_GATEWAY: '匿名币网关', CROSS_CHAIN_BRIDGE: '跨链桥',
  WASH_TRADING: '对敲账户', SUSPICIOUS_TRANSFER: '可疑转账', VERIFIED_BENIGN: '已核实正常',
}
export function tagName(tag: string) { return tagNames[tag] || tag }
export function scenarioName(code: string | null) { return scenarios.find(item => item.code === code)?.name || code || '测试预警' }
export function shorten(value: string | null | undefined, first = 8, last = 5) {
  return !value ? '—' : value.length > first + last + 2 ? value.slice(0, first) + '…' + value.slice(-last) : value
}
export function number(value: number | null | undefined, digits = 2) {
  return value == null ? '—' : new Intl.NumberFormat('zh-CN', { maximumFractionDigits: digits }).format(value)
}
export function compact(value: number | null | undefined) {
  return value == null ? '—' : new Intl.NumberFormat('en', { notation: 'compact', maximumFractionDigits: 2 }).format(value)
}
export function dateTime(value: number | string | null | undefined) {
  if (!value) return '—'
  const date = new Date(typeof value === 'string' && /^\d{4}-\d{2}-\d{2}T[\d:.]+$/.test(value) ? value + 'Z' : value)
  return Number.isNaN(date.valueOf()) ? '—' : new Intl.DateTimeFormat('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hour12: false }).format(date)
}
export function errorMessage(error: unknown) { return error instanceof Error ? error.message : '请求未完成' }
export function tokenColor(name: string) { return getComputedStyle(document.documentElement).getPropertyValue('--' + name).trim() }
