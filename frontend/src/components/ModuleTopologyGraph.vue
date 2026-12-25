<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ZoomIn, ZoomOut, Aim } from '@element-plus/icons-vue'
import type { ModuleTopology, TopologyEdge, TopologyNode } from '@/api/testcase'

const props = defineProps<{
  topology: ModuleTopology
  focusModule?: string | null
  caseCounts?: Record<string, number>
}>()

const emit = defineEmits<{ (e: 'select-module', module: string): void }>()

const NODE_W = 168
const NODE_H = 42
const GAP_X = 76
const GAP_Y = 14
const PAD = 36

const typeColors: Record<string, string> = {
  数据依赖: '#409eff',
  流程前置: '#e6a23c',
  权限依赖: '#f56c6c',
  通知依赖: '#9b59b6',
  基础支撑: '#67c23a',
  引用依赖: '#909399',
  关联依赖: '#a0a4ab'
}

const container = ref<HTMLDivElement | null>(null)
const selected = ref('')
const scale = ref(1)
const tx = ref(0)
const ty = ref(0)

const nodes = computed<TopologyNode[]>(() => props.topology?.nodes ?? [])
const nodeNames = computed(() => new Set(nodes.value.map((n) => n.module)))
const edges = computed<TopologyEdge[]>(() =>
  (props.topology?.edges ?? []).filter(
    (e) => e.from !== e.to && nodeNames.value.has(e.from) && nodeNames.value.has(e.to)
  )
)

const connectedNames = computed(() => {
  const set = new Set<string>()
  edges.value.forEach((e) => {
    set.add(e.from)
    set.add(e.to)
  })
  return set
})

const graphNodes = computed(() => nodes.value.filter((n) => connectedNames.value.has(n.module)))
const isolatedNodes = computed(() => nodes.value.filter((n) => !connectedNames.value.has(n.module)))

const presentTypes = computed(() => {
  const set = new Set<string>()
  edges.value.forEach((e) => {
    if (e.type) set.add(e.type)
  })
  return Array.from(set)
})

function colorOf(type: string) {
  return typeColors[type] ?? '#909399'
}

function markerId(color: string) {
  return 'topo-arrow-' + color.replace('#', '')
}

interface PositionedNode {
  node: TopologyNode
  x: number
  y: number
  layer: number
}

interface GraphLayout {
  positions: Map<string, PositionedNode>
  positioned: PositionedNode[]
  width: number
  height: number
  layerCount: number
}

const layout = computed<GraphLayout>(() => {
  const list = graphNodes.value
  const byName = new Map<string, TopologyNode>()
  list.forEach((n) => byName.set(n.module, n))
  const outMap = new Map<string, string[]>()
  const inMap = new Map<string, string[]>()
  list.forEach((n) => {
    outMap.set(n.module, [])
    inMap.set(n.module, [])
  })
  edges.value.forEach((e) => {
    outMap.get(e.from)?.push(e.to)
    inMap.get(e.to)?.push(e.from)
  })

  // Kahn 分层：from 前置 → to 依赖方，依赖方放在更靠右的层
  const indeg = new Map<string, number>()
  list.forEach((n) => indeg.set(n.module, (inMap.get(n.module) ?? []).length))
  const layer = new Map<string, number>()
  const queue: string[] = []
  list.forEach((n) => {
    if (indeg.get(n.module) === 0) {
      layer.set(n.module, 0)
      queue.push(n.module)
    }
  })
  let head = 0
  while (head < queue.length) {
    const cur = queue[head++]
    const curLayer = layer.get(cur) ?? 0
    for (const nxt of outMap.get(cur) ?? []) {
      layer.set(nxt, Math.max(layer.get(nxt) ?? 0, curLayer + 1))
      const d = (indeg.get(nxt) ?? 1) - 1
      indeg.set(nxt, d)
      if (d === 0) queue.push(nxt)
    }
  }
  // 环上的节点：按已确定前置的层号往后放，保证全部可见
  const leftover = list.filter((n) => !layer.has(n.module))
  if (leftover.length) {
    let maxLayer = 0
    layer.forEach((v) => {
      if (v > maxLayer) maxLayer = v
    })
    leftover.forEach((n) => {
      const predLayers = (inMap.get(n.module) ?? [])
        .map((p) => layer.get(p))
        .filter((v): v is number => v !== undefined)
      const l = predLayers.length ? Math.max(...predLayers) + 1 : maxLayer + 1
      layer.set(n.module, l)
    })
  }

  let layerCount = 1
  layer.forEach((v) => {
    if (v + 1 > layerCount) layerCount = v + 1
  })
  const columns: string[][] = []
  for (let i = 0; i < layerCount; i++) columns.push([])
  list.forEach((n) => {
    const l = layer.get(n.module) ?? 0
    columns[l].push(n.module)
  })

  // 两次重心排序，减少连线交叉
  for (let pass = 0; pass < 2; pass++) {
    const pos = new Map<string, number>()
    columns.forEach((col) => {
      col.forEach((name, i) => pos.set(name, col.length > 1 ? i / (col.length - 1) : 0))
    })
    columns.forEach((col) => {
      const score = new Map<string, number>()
      col.forEach((name) => {
        const neighbors = [...(inMap.get(name) ?? []), ...(outMap.get(name) ?? [])]
          .map((p) => pos.get(p))
          .filter((v): v is number => v !== undefined)
        const own = pos.get(name) ?? 0
        score.set(
          name,
          neighbors.length ? neighbors.reduce((a, b) => a + b, 0) / neighbors.length : own
        )
      })
      col.sort((a, b) => (score.get(a) ?? 0) - (score.get(b) ?? 0) || a.localeCompare(b))
    })
  }

  let maxCol = 1
  columns.forEach((c) => {
    if (c.length > maxCol) maxCol = c.length
  })
  const innerHeight = maxCol * NODE_H + (maxCol - 1) * GAP_Y
  const positions = new Map<string, PositionedNode>()
  const positioned: PositionedNode[] = []
  let maxX = 0
  let maxY = 0
  columns.forEach((col, li) => {
    const colHeight = col.length * NODE_H + Math.max(0, col.length - 1) * GAP_Y
    const offsetY = PAD + (innerHeight - colHeight) / 2
    col.forEach((name, i) => {
      const node = byName.get(name)
      if (!node) return
      const x = PAD + li * (NODE_W + GAP_X)
      const y = offsetY + i * (NODE_H + GAP_Y)
      const item: PositionedNode = { node, x, y, layer: li }
      positions.set(name, item)
      positioned.push(item)
      if (x + NODE_W > maxX) maxX = x + NODE_W
      if (y + NODE_H > maxY) maxY = y + NODE_H
    })
  })
  return {
    positions,
    positioned,
    width: maxX + PAD,
    height: maxY + PAD,
    layerCount
  }
})

const relatedNames = computed(() => {
  const set = new Set<string>()
  if (!selected.value) return set
  set.add(selected.value)
  edges.value.forEach((e) => {
    if (e.from === selected.value) set.add(e.to)
    if (e.to === selected.value) set.add(e.from)
  })
  return set
})

interface RenderedEdge {
  key: string
  edge: TopologyEdge
  d: string
  color: string
  lit: boolean
}

const renderedEdges = computed<RenderedEdge[]>(() => {
  const { positions } = layout.value
  const sel = selected.value
  const result: RenderedEdge[] = []
  edges.value.forEach((e, idx) => {
    const a = positions.get(e.from)
    const b = positions.get(e.to)
    if (!a || !b) return
    const x1 = a.x + NODE_W
    const y1 = a.y + NODE_H / 2
    const x2 = b.x
    const y2 = b.y + NODE_H / 2
    const dx = x2 - x1
    let d = ''
    if (dx >= 12) {
      const c = Math.max(28, dx * 0.45)
      d = 'M ' + x1 + ' ' + y1 + ' C ' + (x1 + c) + ' ' + y1 + ', ' + (x2 - c) + ' ' + y2 + ', ' + x2 + ' ' + y2
    } else {
      // 反向 / 同层边：绕一个弧线，避免看起来像正向直连
      const bend = 46
      d = 'M ' + x1 + ' ' + y1 + ' C ' + (x1 + bend) + ' ' + (y1 - 34) + ', ' + (x2 - bend) + ' ' + (y2 + 34) + ', ' + x2 + ' ' + y2
    }
    result.push({
      key: e.from + '|' + e.to + '|' + idx,
      edge: e,
      d,
      color: colorOf(e.type),
      lit: !sel || e.from === sel || e.to === sel
    })
  })
  return result
})

const selectedNode = computed<TopologyNode | null>(() => {
  if (!selected.value) return null
  return nodes.value.find((n) => n.module === selected.value) ?? null
})

const upstreamOf = computed(() => edges.value.filter((e) => e.to === selected.value))
const downstreamOf = computed(() => edges.value.filter((e) => e.from === selected.value))

function shortName(name: string) {
  return name.length > 10 ? name.slice(0, 9) + '…' : name
}

function metaText(node: TopologyNode) {
  const base = node.abbr + ' · ' + node.pointCount + ' 点'
  const count = props.caseCounts ? props.caseCounts[node.module] : undefined
  return count === undefined ? base : base + ' · ' + count + ' 例'
}

function selectNode(name: string) {
  if (dragMoved) return
  selected.value = name
  emit('select-module', name)
}

function selectAndCenter(name: string) {
  selected.value = name
  emit('select-module', name)
  const pos = layout.value.positions.get(name)
  const el = container.value
  if (!pos || !el) return
  const s = Math.max(scale.value, 0.8)
  scale.value = s
  tx.value = el.clientWidth / 2 - (pos.x + NODE_W / 2) * s
  ty.value = el.clientHeight / 2 - (pos.y + NODE_H / 2) * s
}

function fit() {
  const el = container.value
  if (!el) return
  const cw = el.clientWidth
  const ch = el.clientHeight
  const { width, height } = layout.value
  if (!cw || !ch || !width || !height) return
  const raw = Math.min(cw / width, ch / height)
  const s = Math.max(0.12, Math.min(raw, 1))
  scale.value = s
  tx.value = (cw - width * s) / 2
  ty.value = Math.max(8, (ch - height * s) / 2)
  hasFitted = true
}

function zoomBy(factor: number) {
  const el = container.value
  if (!el) return
  const cx = el.clientWidth / 2
  const cy = el.clientHeight / 2
  const old = scale.value
  const next = Math.min(2.4, Math.max(0.1, old * factor))
  tx.value = cx - (cx - tx.value) * (next / old)
  ty.value = cy - (cy - ty.value) * (next / old)
  scale.value = next
}

function onWheel(ev: WheelEvent) {
  const el = container.value
  if (!el) return
  const rect = el.getBoundingClientRect()
  const mx = ev.clientX - rect.left
  const my = ev.clientY - rect.top
  const old = scale.value
  const next = Math.min(2.4, Math.max(0.1, old * (ev.deltaY < 0 ? 1.12 : 1 / 1.12)))
  tx.value = mx - (mx - tx.value) * (next / old)
  ty.value = my - (my - ty.value) * (next / old)
  scale.value = next
}

let hasFitted = false
let resizeObserver: ResizeObserver | null = null
let dragging = false
let dragMoved = false
let startX = 0
let startY = 0
let startTx = 0
let startTy = 0

function onMouseDown(ev: MouseEvent) {
  if (ev.button !== 0) return
  dragging = true
  dragMoved = false
  startX = ev.clientX
  startY = ev.clientY
  startTx = tx.value
  startTy = ty.value
  window.addEventListener('mousemove', onMouseMove)
  window.addEventListener('mouseup', onMouseUp)
}

function onMouseMove(ev: MouseEvent) {
  if (!dragging) return
  const dx = ev.clientX - startX
  const dy = ev.clientY - startY
  if (Math.abs(dx) > 3 || Math.abs(dy) > 3) dragMoved = true
  tx.value = startTx + dx
  ty.value = startTy + dy
}

function onMouseUp() {
  dragging = false
  window.removeEventListener('mousemove', onMouseMove)
  window.removeEventListener('mouseup', onMouseUp)
  window.setTimeout(() => {
    dragMoved = false
  }, 60)
}

function resetSelection() {
  selected.value = ''
}

watch(
  () => props.focusModule,
  (name) => {
    if (name) {
      nextTick(() => selectAndCenter(name))
    }
  },
  { immediate: true }
)

watch(
  () => [props.topology?.nodes?.length, props.topology?.edges?.length],
  () => {
    if (selected.value && !nodeNames.value.has(selected.value)) selected.value = ''
    hasFitted = false
    nextTick(() => fit())
  }
)

onMounted(() => {
  nextTick(() => fit())
  // 拓扑页初始在隐藏的 tab 里，容器从 0 宽变成可见时补一次适应画布
  if (container.value && typeof ResizeObserver !== 'undefined') {
    resizeObserver = new ResizeObserver(() => {
      const el = container.value
      if (!el || !el.clientWidth) return
      if (!hasFitted) fit()
      if (props.focusModule) selectAndCenter(props.focusModule)
    })
    resizeObserver.observe(container.value)
  }
})

onBeforeUnmount(() => {
  onMouseUp()
  resizeObserver?.disconnect()
  resizeObserver = null
})
</script>

<template>
  <div class="topology-wrap">
    <div class="graph-toolbar">
      <div class="legend">
        <span class="legend-item">
          <i class="legend-dot" style="background: #909399"></i>
          未发现依赖关系的模块：{{ isolatedNodes.length }} 个
        </span>
        <span v-for="t in presentTypes" :key="t" class="legend-item">
          <i class="legend-dot" :style="{ background: colorOf(t) }"></i>{{ t }}
        </span>
      </div>
      <div class="tools">
        <el-button size="small" :icon="ZoomOut" @click="zoomBy(1 / 1.2)">缩小</el-button>
        <el-button size="small" :icon="ZoomIn" @click="zoomBy(1.2)">放大</el-button>
        <el-button size="small" :icon="Aim" @click="fit">适应画布</el-button>
        <el-button v-if="selected" size="small" @click="resetSelection">取消选中</el-button>
      </div>
    </div>

    <div class="graph-body">
      <div class="canvas-box">
        <div
          ref="container"
          class="graph-canvas"
          :class="{ grabbing: false }"
          @mousedown="onMouseDown"
          @wheel.prevent="onWheel"
        >
          <div v-if="!nodes.length" class="empty-overlay">
            还没有模块依赖数据，请先拆分需求点，再点上方「分析依赖关系」
          </div>
          <div v-else-if="!graphNodes.length" class="empty-overlay">
            当前拓扑里没有模块间依赖边，可点上方「分析依赖关系」重新分析
          </div>
          <svg v-else class="graph-svg" width="100%" height="100%">
            <defs>
              <marker
                v-for="t in presentTypes"
                :id="markerId(colorOf(t))"
                :key="'mk-' + t"
                markerWidth="9"
                markerHeight="9"
                refX="8.5"
                refY="4.5"
                orient="auto"
              >
                <path d="M0,0 L9,4.5 L0,9 z" :fill="colorOf(t)" />
              </marker>
            </defs>
            <g :transform="'translate(' + tx + ' ' + ty + ') scale(' + scale + ')'">
              <g class="edges">
                <path
                  v-for="e in renderedEdges"
                  :key="e.key"
                  :d="e.d"
                  fill="none"
                  :stroke="e.color"
                  :stroke-width="e.lit ? 1.6 : 1"
                  :opacity="e.lit ? 0.8 : 0.12"
                  :marker-end="'url(#' + markerId(e.color) + ')'"
                >
                  <title>{{ e.edge.from }} → {{ e.edge.to }}（{{ e.edge.type }}）{{ e.edge.reason }}</title>
                </path>
              </g>
              <g class="nodes">
                <g
                  v-for="p in layout.positioned"
                  :key="p.node.module"
                  :transform="'translate(' + p.x + ' ' + p.y + ')'"
                  class="node-group"
                  :opacity="selected && !relatedNames.has(p.node.module) ? 0.35 : 1"
                  @click.stop="selectNode(p.node.module)"
                  @dblclick.stop="selectAndCenter(p.node.module)"
                >
                  <title>{{ p.node.module }}（{{ p.node.abbr }}，{{ p.node.pointCount }} 个需求点）{{ p.node.summary }}</title>
                  <rect
                    class="node-rect"
                    :width="NODE_W"
                    :height="NODE_H"
                    rx="6"
                    :class="{ selected: selected === p.node.module, related: !!selected && selected !== p.node.module && relatedNames.has(p.node.module) }"
                  />
                  <rect
                    :width="4"
                    :height="NODE_H - 10"
                    x="0"
                    y="5"
                    rx="2"
                    :fill="selected === p.node.module ? '#409eff' : '#c6e2ff'"
                  />
                  <text x="14" y="18" class="node-name">{{ shortName(p.node.module) }}</text>
                  <text x="14" y="33" class="node-meta">{{ metaText(p.node) }}</text>
                </g>
              </g>
            </g>
          </svg>
        </div>
        <div class="canvas-hint">滚轮缩放 · 按住拖动平移 · 单击节点查看职责与依赖原因 · 双击节点放大定位 · 悬停连线看依赖原因</div>
      </div>

      <div class="side-panel">
        <template v-if="selectedNode">
          <div class="side-head">
            <span class="side-title">{{ selectedNode.module }}</span>
            <el-tag size="small" type="info" effect="plain">{{ selectedNode.abbr }}</el-tag>
            <el-tag size="small" effect="plain">{{ selectedNode.pointCount }} 个需求点</el-tag>
          </div>
          <div class="side-block">
            <div class="side-label">模块职责</div>
            <div class="side-text">{{ selectedNode.summary || '暂无摘要' }}</div>
          </div>
          <div class="side-block">
            <div class="side-label">前置依赖（{{ upstreamOf.length }}）· 测试时先测这些</div>
            <div v-if="!upstreamOf.length" class="side-empty">无（可作为起点模块）</div>
            <div
              v-for="e in upstreamOf"
              :key="'up-' + e.from"
              class="dep-item clickable"
              @click="selectAndCenter(e.from)"
            >
              <div class="dep-item-head">
                <span class="dep-target">{{ e.from }}</span>
                <span class="dep-type" :style="{ color: colorOf(e.type), borderColor: colorOf(e.type) }">{{ e.type }}</span>
              </div>
              <div class="dep-reason">{{ e.reason }}</div>
            </div>
          </div>
          <div class="side-block">
            <div class="side-label">被依赖（{{ downstreamOf.length }}）· 这些模块依赖本模块</div>
            <div v-if="!downstreamOf.length" class="side-empty">无（可作为终点模块）</div>
            <div
              v-for="e in downstreamOf"
              :key="'down-' + e.to"
              class="dep-item clickable"
              @click="selectAndCenter(e.to)"
            >
              <div class="dep-item-head">
                <span class="dep-target">{{ e.to }}</span>
                <span class="dep-type" :style="{ color: colorOf(e.type), borderColor: colorOf(e.type) }">{{ e.type }}</span>
              </div>
              <div class="dep-reason">{{ e.reason }}</div>
            </div>
          </div>
          <div v-if="!layout.positions.has(selectedNode.module)" class="side-block">
            <div class="side-empty">该模块没有被识别出依赖边，单独列在下方清单里</div>
          </div>
        </template>
        <template v-else>
          <div class="side-title">使用说明</div>
          <div class="side-text">
            箭头方向为「前置模块 → 依赖模块」：左侧是被依赖的模块，测试顺序建议先测左侧、再测右侧。
          </div>
          <div class="side-text">
            点击图中任意模块（或下方单独列出的模块），这里会显示它的职责摘要、前置依赖、被依赖模块以及每条依赖的具体原因。
          </div>
          <div class="side-text">节点数：{{ nodes.length }} 个模块 · {{ edges.length }} 条依赖边</div>
        </template>
      </div>
    </div>

    <div v-if="isolatedNodes.length" class="isolated-box">
      <div class="isolated-title">未发现依赖关系的模块（{{ isolatedNodes.length }}）</div>
      <div class="isolated-list">
        <span
          v-for="n in isolatedNodes"
          :key="n.module"
          class="isolated-chip"
          :class="{ active: selected === n.module }"
          @click="selectNode(n.module)"
        >
          {{ n.module }}<em>{{ n.abbr }} · {{ n.pointCount }}</em>
        </span>
      </div>
    </div>
  </div>
</template>

<style scoped>
.topology-wrap {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.graph-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}

.legend {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
}

.legend-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  color: #606266;
}

.legend-dot {
  display: inline-block;
  width: 10px;
  height: 10px;
  border-radius: 2px;
}

.tools {
  display: flex;
  align-items: center;
  gap: 6px;
}

.graph-body {
  display: flex;
  gap: 10px;
  align-items: stretch;
}

.canvas-box {
  flex: 1 1 auto;
  min-width: 0;
  border: 1px solid #ebeef5;
  border-radius: 6px;
  overflow: hidden;
  background: #fafcff;
}

.graph-canvas {
  position: relative;
  width: 100%;
  height: 620px;
  cursor: grab;
  user-select: none;
  overflow: hidden;
  background-image: radial-gradient(#e6ebf2 1px, transparent 1px);
  background-size: 18px 18px;
}

.graph-canvas:active {
  cursor: grabbing;
}

.graph-svg {
  display: block;
}

.node-group {
  cursor: pointer;
}

.node-rect {
  fill: #ffffff;
  stroke: #c0d9f6;
  stroke-width: 1.2;
}

.node-rect.related {
  stroke: #409eff;
  stroke-width: 1.6;
  fill: #f4f9ff;
}

.node-rect.selected {
  stroke: #409eff;
  stroke-width: 2.4;
  fill: #ecf5ff;
}

.node-name {
  font-size: 12px;
  font-weight: 600;
  fill: #303133;
}

.node-meta {
  font-size: 10px;
  fill: #909399;
}

.empty-overlay {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #909399;
  font-size: 13px;
  padding: 0 24px;
  text-align: center;
}

.canvas-hint {
  padding: 5px 10px;
  font-size: 11px;
  color: #a8abb2;
  border-top: 1px dashed #ebeef5;
  background: #fff;
}

.side-panel {
  flex: 0 0 300px;
  width: 300px;
  border: 1px solid #ebeef5;
  border-radius: 6px;
  padding: 10px 12px;
  background: #fff;
  max-height: 668px;
  overflow: auto;
  box-sizing: border-box;
}

.side-head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 8px;
}

.side-title {
  font-size: 14px;
  font-weight: 600;
  color: #303133;
}

.side-block {
  margin-bottom: 12px;
}

.side-label {
  font-size: 12px;
  font-weight: 600;
  color: #606266;
  margin-bottom: 4px;
}

.side-text {
  font-size: 12px;
  color: #606266;
  line-height: 1.6;
  margin-bottom: 8px;
  word-break: break-word;
}

.side-empty {
  font-size: 12px;
  color: #a8abb2;
}

.dep-item {
  border: 1px solid #ebeef5;
  border-radius: 4px;
  padding: 6px 8px;
  margin-bottom: 6px;
  background: #fafafa;
}

.dep-item.clickable {
  cursor: pointer;
}

.dep-item.clickable:hover {
  background: #ecf5ff;
  border-color: #b3d8ff;
}

.dep-item-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  margin-bottom: 3px;
}

.dep-target {
  font-size: 12px;
  font-weight: 600;
  color: #303133;
}

.dep-type {
  font-size: 11px;
  border: 1px solid;
  border-radius: 8px;
  padding: 0 5px;
  line-height: 1.5;
  white-space: nowrap;
}

.dep-reason {
  font-size: 11px;
  color: #909399;
  line-height: 1.5;
  word-break: break-word;
}

.isolated-box {
  border: 1px dashed #dcdfe6;
  border-radius: 6px;
  padding: 8px 10px;
  background: #fafafa;
}

.isolated-title {
  font-size: 12px;
  color: #606266;
  margin-bottom: 6px;
}

.isolated-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  max-height: 140px;
  overflow: auto;
}

.isolated-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 8px;
  border-radius: 10px;
  border: 1px solid #dcdfe6;
  background: #fff;
  font-size: 12px;
  color: #606266;
  cursor: pointer;
}

.isolated-chip em {
  font-style: normal;
  font-size: 11px;
  color: #a8abb2;
}

.isolated-chip:hover {
  border-color: #b3d8ff;
  color: #409eff;
}

.isolated-chip.active {
  border-color: #409eff;
  color: #409eff;
  background: #ecf5ff;
}
</style>
