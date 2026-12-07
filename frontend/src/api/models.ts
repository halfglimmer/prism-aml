export type RiskLevel = 'HIGH' | 'MEDIUM' | 'LOW'
export type Role = 'ANALYST' | 'RISK_ADMIN' | 'SYS_ADMIN'
export type Direction = 'IN' | 'OUT' | 'BOTH'
export type Disposition = 'CONFIRMED' | 'FALSE_POSITIVE' | 'ESCALATED' | 'CLOSED'
export type AlertStatus = 'PENDING' | Disposition
export type Granularity = 'DAY' | 'WEEK' | 'MONTH'
export interface Result<T> { code: number; message: string; data: T; timestamp?: string }
export interface Page<T> { page: number; size: number; total: number; records: T[] }
export interface Tokens { accessToken: string; refreshToken: string; tokenType: string; expiresIn: number }
export interface Menu { code: string; name: string; parentCode: string | null; path: string | null; sortOrder: number }
export interface Profile { userId: number; username: string; displayName: string; roles: Role[]; permissions: string[]; menus: Menu[] }
export interface Wallet { id: string; address: string; chain: string; chains: string[]; totalIn: number; totalOut: number; txCount: number; pageRank: number; communityId: number | null; riskScore: number; riskLevel: RiskLevel; tags: string[] }
export interface Edge { id: string; source: string; target: string; type: 'TRANSFER' | 'BRIDGE_LINK'; txHash: string | null; amount: number; currency: string; timestamp: number; gasFee: number | null; batchId: string | null; chain: string | null; fromChain: string | null; toChain: string | null; tags: string[] }
export interface Community { communityId: number; memberCount: number; averageRiskScore: number }
export interface Expansion { nodes: Wallet[]; edges: Edge[]; communities: Community[] }
export interface ExpandBody { centerAddress: string; direction: Direction; hops: number; minAmount: number; startTime: number | null; endTime: number | null; existingNodeIds: string[] }
export interface Stats { walletCount: number; transferCount: number; bridgeCount: number; riskLevels: Record<RiskLevel, number>; communityCount: number }
export interface Amount { currency: string; amount: number }
export interface Counterparty { address: string; totalAmount: number; txCount: number; currencies: Amount[] }
export interface Evidence {
  taskId?: number
  addresses?: string[]
  txHashes?: string[]
  path?: Array<{ source: string; target: string; timestamp: number; txHash: string | null; type: string }>
  actual?: Record<string, unknown>
  thresholds?: Record<string, unknown>
  test?: boolean
  truncated?: boolean
}
export interface DossierAlert { alertNo: string; walletAddress: string; txHash: string | null; ruleCode: string; typology: string; riskScore: number; riskLevel: RiskLevel; status: AlertStatus; evidence: Evidence; createdAt: string }
export interface Alert { id: number; alertNo: string; walletAddress: string | null; txHash: string | null; ruleId: number; ruleCode: string | null; typology: string | null; riskScore: number; riskLevel: RiskLevel; status: AlertStatus; evidenceJson: Evidence; assigneeId: number | null; reviewComment: string | null; createdAt: string; updatedAt: string }
export interface AnnotationInput { targetType: 'ADDRESS' | 'TRANSACTION'; targetValue: string; tagCode?: string; note?: string; riskWeight?: number }
export interface Annotation extends Omit<AnnotationInput, 'tagCode' | 'note' | 'riskWeight'> { id: number; tagCode: string | null; tagName: string | null; note: string | null; riskWeight: number | null; updatedAt: string }
export interface Dossier { wallet: Wallet; risk: { totalScore: number; ruleScore: number; graphScore: number; tagScore: number; riskLevel: RiskLevel }; pageRankPercentile: number; community: Community | null; communityMembers: Wallet[]; annotations: Annotation[]; topInboundCounterparties: Counterparty[]; topOutboundCounterparties: Counterparty[]; recentTransactions: Edge[]; alerts: DossierAlert[] }
export interface AddressHit { address: string; chain: string; riskLevel: RiskLevel; riskScore: number }
export interface TransactionHit { txHash: string; fromAddress: string; toAddress: string; chain: string; timestamp: number }
export interface LabelHit { id: number; targetType: 'ADDRESS' | 'TRANSACTION'; targetValue: string; tagCode: string | null; tagName: string | null; note: string | null }
export interface CaseHit { caseNo: string; title: string; typology: string; status: string }
export interface SearchResults { addresses: AddressHit[]; transactions: TransactionHit[]; labels: LabelHit[]; cases: CaseHit[] }
export interface Radar { pendingCount: number; todayNewCount: number; highRiskWalletCount: number; trackedTotalAmount: number; trackedAmounts: Amount[]; typologyDistribution: Record<string, number>; topRiskWallets: Array<Pick<Wallet, 'address' | 'chain' | 'riskScore' | 'pageRank' | 'communityId'>>; recentAlerts: Alert[] }
export interface Reports { granularity: Granularity; trend: Array<{ period: string; total: number; high: number; medium: number; low: number }>; riskCounts: Record<RiskLevel, number>; riskShare: Record<RiskLevel, number>; ruleRanking: Array<{ ruleId: number; ruleCode: string; ruleName: string; hits: number }>; dispositionFunnel: { total: number; handled: number; pending: number; handledRate: number }; communityRisk: Array<Community & { highRiskCount: number }> }
export interface DemoProgress { batchId: string | null; seedAddresses: Record<string, string>; calculated: boolean; taskId: number | null; taskStatus: 'PENDING' | 'RUNNING' | 'FAILED' | 'SUCCEEDED' | 'CANCELLED' | null; hitCount: number | null }
