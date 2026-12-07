import type { Edge, Wallet } from '../api/models'

export interface Position { x: number; y: number }

export function positionNewWallets(nodes: Wallet[], edges: Edge[], positions: Map<string, Position>, center: string) {
  const hasFixedWallets = positions.size > 0
  if (center && !positions.has(center)) positions.set(center, { x: 0, y: 0 })
  const links = new Map<string, string[]>()
  for (const edge of edges) {
    if (!links.has(edge.source)) links.set(edge.source, [])
    if (!links.has(edge.target)) links.set(edge.target, [])
    links.get(edge.source)?.push(edge.target)
    links.get(edge.target)?.push(edge.source)
  }
  const pending = new Set(nodes.map(wallet => wallet.id).filter(id => !positions.has(id)))
  const added = [...pending]
  const around = new Map<string, number>()
  while (pending.size) {
    const placed = [...pending].map(id => ({ id, anchor: links.get(id)?.find(neighbor => positions.has(neighbor)) }))
      .filter(entry => entry.anchor)
    const entries = placed.length ? placed : [...pending].map(id => ({ id, anchor: center }))
    for (const { id, anchor } of entries) {
      const key = anchor ?? center
      const origin = positions.get(key) ?? { x: 0, y: 0 }
      const index = around.get(key) ?? 0
      around.set(key, index + 1)
      const angle = index * Math.PI * (3 - Math.sqrt(5)) + (origin.x - origin.y) / 120
      let radius = 136 + 16 * Math.sqrt(index)
      let proposed: Position
      do {
        proposed = { x: origin.x + Math.cos(angle) * radius, y: origin.y + Math.sin(angle) * radius }
        radius += 30
      } while ([...positions.values()].some(point => Math.hypot(point.x - proposed.x, point.y - proposed.y) < 94))
      positions.set(id, proposed)
      pending.delete(id)
    }
  }
  if (hasFixedWallets && added.length) relax(added, links, positions)
}

function relax(added: string[], links: Map<string, string[]>, positions: Map<string, Position>) {
  for (let tick = 0; tick < 16; tick++) {
    const updates = new Map<string, Position>()
    for (const id of added) {
      const point = positions.get(id)!
      let dx = 0
      let dy = 0
      for (const neighbor of new Set(links.get(id))) {
        const other = positions.get(neighbor)
        if (!other || neighbor === id) continue
        const distance = Math.max(1, Math.hypot(other.x - point.x, other.y - point.y))
        const spring = ((distance - 146) / distance) * .035
        dx += (other.x - point.x) * spring
        dy += (other.y - point.y) * spring
      }
      for (const other of positions.values()) {
        if (other === point) continue
        const horizontal = point.x - other.x
        const vertical = point.y - other.y
        const squaredDistance = horizontal * horizontal + vertical * vertical
        if (squaredDistance >= 106 * 106 || squaredDistance < 1) continue
        const distance = Math.sqrt(squaredDistance)
        const repulsion = ((106 - distance) / distance) * .16
        dx += horizontal * repulsion
        dy += vertical * repulsion
      }
      const cooling = (16 - tick) / 16
      const step = Math.min(cooling, 20 / Math.max(1, Math.hypot(dx, dy)))
      updates.set(id, { x: point.x + dx * step, y: point.y + dy * step })
    }
    for (const [id, point] of updates) positions.set(id, point)
  }
}
