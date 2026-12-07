<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { init, use, type EChartsType, type ComposeOption } from 'echarts/core'
import { GaugeChart, LineChart, PieChart, RadarChart, type GaugeSeriesOption, type LineSeriesOption, type PieSeriesOption, type RadarSeriesOption } from 'echarts/charts'
import { GridComponent, LegendComponent, RadarComponent, TooltipComponent, type GridComponentOption, type LegendComponentOption, type RadarComponentOption, type TooltipComponentOption } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'

use([GaugeChart, LineChart, PieChart, RadarChart, GridComponent, LegendComponent, RadarComponent, TooltipComponent, CanvasRenderer])
type ChartOption = ComposeOption<GaugeSeriesOption | LineSeriesOption | PieSeriesOption | RadarSeriesOption | GridComponentOption | LegendComponentOption | RadarComponentOption | TooltipComponentOption>
const props = defineProps<{ option: ChartOption; label: string }>()
const element = ref<HTMLDivElement>()
let chart: EChartsType | undefined
let resize: ResizeObserver | undefined
onMounted(() => {
  if (!element.value) return
  chart = init(element.value)
  chart.setOption(props.option)
  resize = new ResizeObserver(entries => {
    if (entries[0]?.contentRect.width && entries[0]?.contentRect.height) chart?.resize()
  })
  resize.observe(element.value)
})
watch(() => props.option, option => chart?.setOption(option, { notMerge: true }), { deep: true })
onBeforeUnmount(() => { resize?.disconnect(); chart?.dispose() })
</script>

<template><div ref="element" class="chart-host" role="img" :aria-label="label"></div></template>
<style scoped>.chart-host { width:100%; min-width:0; height:100%; min-height:80px }</style>
