import G6, { type IShape, type NodeConfig, type EdgeConfig } from '@antv/g6'
import { shorten, tagName } from '../../lib/format'

interface NodeVisual extends NodeConfig {
  walletAddress: string; tags: string[]; tone: string; ink: string; background: string; selected: boolean; hub: boolean
}
interface EdgeVisual extends EdgeConfig { flowColor?: string; motion?: boolean }

let registered = false
export function registerGraphShapes() {
  if (registered) return
  registered = true
  G6.registerNode('prism-wallet', {
    update: undefined,
    draw(config, group) {
      const cfg = config as NodeVisual
      const radius = Number(cfg.size) / 2
      if (cfg.hub || cfg.selected) {
        const halo = group?.addShape('circle', { attrs: { r: radius + 6, stroke: cfg.tone, lineWidth: 1, opacity: .48 },
          name: 'wallet-halo', capture: false })
        if (cfg.hub && !matchMedia('(prefers-reduced-motion: reduce)').matches) {
          halo?.animate((ratio: number) => ({ r: radius + 3 + 10 * ratio, opacity: .65 * (1 - ratio) }), { duration: 2300, repeat: true })
        }
      }
      const key = group?.addShape('circle', { name: 'wallet-body', attrs: { r: radius, fill: cfg.background,
        stroke: cfg.tone, shadowColor: cfg.tone, shadowBlur: cfg.selected ? 21 : cfg.hub ? 16 : 5, lineWidth: cfg.selected ? 2.7 : 1.5 } })
      group?.addShape('circle', { name: 'wallet-center', capture: false, attrs: { r: Math.max(3, radius * .27),
        fill: cfg.tone, opacity: .82 } })
      group?.addShape('text', { name: 'wallet-address', capture: false, attrs: { y: radius + 13, textAlign: 'center',
        textBaseline: 'middle', fontFamily: 'Consolas, monospace', fontSize: 11, fill: cfg.ink, text: shorten(cfg.walletAddress, 6, 4) } })
      if (cfg.tags.length) {
        const label = cfg.tags.slice(0, 2).map(tagName).join(' / ')
        const text = label.length > 15 ? label.slice(0, 13) + '…' : label
        const width = Math.min(120, Math.max(41, text.length * 9 + 12))
        group?.addShape('rect', { name: 'wallet-tag-bg', capture: false, attrs: { x: -width / 2, y: radius + 23,
          width, height: 15, radius: 4, fill: cfg.background, stroke: cfg.tone, lineWidth: .5 } })
        group?.addShape('text', { name: 'wallet-tag', capture: false, attrs: { y: radius + 30.5,
          textAlign: 'center', textBaseline: 'middle', fontSize: 9, fill: cfg.ink, text } })
      }
      return key as IShape
    },
  }, 'single-node')
  G6.registerEdge('prism-flow', {
    afterDraw(config, group) { animateFlow(config as EdgeVisual, group?.getChildren()[0] as IShape, group) },
    afterUpdate(config, item) {
      const group = item?.getContainer()
      const old = group?.find(shape => shape.get('name') === 'transfer-pulse')
      old?.stopAnimate()
      old?.remove()
      animateFlow(config as EdgeVisual, item?.getKeyShape() as IShape, group)
    },
  }, 'line')
}

function animateFlow(config: EdgeVisual, line: IShape, group: import('@antv/g6').IGroup | undefined) {
  const path = line as IShape & { getPoint?: (ratio: number) => { x: number; y: number } }
  if (!config.motion || !path?.getPoint || matchMedia('(prefers-reduced-motion: reduce)').matches) return
  const shape = group?.addShape('circle', { name: 'transfer-pulse', capture: false,
    attrs: { x: 0, y: 0, r: 2.3, fill: config.flowColor } })
  shape?.animate((ratio: number) => {
    const position = path.getPoint?.(ratio)
    return position ? { x: position.x, y: position.y } : { opacity: 0 }
  }, { duration: 2150, repeat: true })
}
