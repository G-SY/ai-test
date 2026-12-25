<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch, watchEffect } from 'vue'
import { Aim, Expand, Fold, FullScreen, ZoomIn, ZoomOut } from '@element-plus/icons-vue'
import type { TestCaseItem } from '@/api/testcase'

interface MindmapPointGroup {
  key: string
  pointId: string
  summary: string
  cases: TestCaseItem[]
}

interface MindmapModuleGroup {
  module: string
  abbr: string
  pointGroups: MindmapPointGroup[]
  cases: TestCaseItem[]
}

const props = defineProps<{
  groups: MindmapModuleGroup[]
  selectedCaseId?: string
  filtering?: boolean
  totalCases: number
}>()

const emit = defineEmits<{ (e: 'select-case', id: string): void }>()

const H_GAP = 56
const V_GAP = 12
const PAD = 32
const MAX_NODES = 2500
const EXPAND_ALL_CASE_LIMIT = 400

interface MNode {
  id: string
  kind: 'root' | 'module' | 'point' | 'case'
  label: string
  sub?: string
  count: number
  w: number
  h: number
  caseItem?: TestCaseItem
  expandable: boolean
  expanded: boolean
  parentId?: string
  children: MNode[]
  // 布局产物
  kept?: MNode[]
  span?: number
  x: number
  y: number
}

const wrap = ref<HTMLDivElement | null>(null)
const container = ref<HTMLDivElement | null>(null)
const minimapRef = ref<HTMLCanvasElement | null>(null)
const scale = ref(1)
const tx = ref(0)
const ty = ref(0)
const viewW = ref(0)
const viewH = ref(0)
const fullscreen = ref(false)
const expandedIds = ref<Record<string, boolean>>({})
const notice = ref('')
let noticeTimer: number | undefined

const selectedCaseNodeId = computed(() => (props.selectedCaseId ? 'c:' + props.selectedCaseId : ''))

function showNotice(msg: string) {
  notice.value = msg
  if (noticeTimer) window.clearTimeout(noticeTimer)
  noticeTimer = window.setTimeout(() => {
    notice.value = ''
  }, 4000)
}

function isExpanded(id: string) {
  const v = expandedIds.value[id]
  if (v !== undefined) return v
  return !!props.filtering
}

interface LayoutResult {
  nodes: MNode[]
  edges: { from: MNode; to: MNode; key: string }[]
  byId: Map<string, MNode>
  width: number
  height: number
  overBudget: boolean
}

const layout = computed<LayoutResult>(() => {
  // 构建整棵树（展开状态决定可见子节点）
  const root: MNode = {
    id: 'root',
    kind: 'root',
    label: '全部用例',
    count: props.totalCases,
    w: 166,
    h: 50,
    expandable: true,
    expanded: true,
    children: [],
    x: 0,
    y: 0
  }
  props.groups.forEach((g) => {
    const moduleId = 'm:' + g.module
    const mod: MNode = {
      id: moduleId,
      kind: 'module',
      label: g.module,
      sub: g.abbr,
      count: g.cases.length,
      w: 212,
      h: 44,
      expandable: g.pointGroups.length > 0,
      expanded: isExpanded(moduleId),
      parentId: 'root',
      children: [],
      x: 0,
      y: 0
    }
    g.pointGroups.forEach((pg) => {
      const pointId = 'p:' + g.module + ':' + pg.pointId
      const point: MNode = {
        id: pointId,
        kind: 'point',
        label: pg.pointId,
        sub: pg.summary,
        count: pg.cases.length,
        w: 286,
        h: 38,
        expandable: pg.cases.length > 0,
        expanded: isExpanded(pointId),
        parentId: moduleId,
        children: [],
        x: 0,
        y: 0
      }
      pg.cases.forEach((c) => {
        point.children.push({
          id: 'c:' + c.id,
          kind: 'case',
          label: c.title,
          sub: c.priority,
          count: 0,
          w: 330,
          h: 56,
          caseItem: c,
          expandable: false,
          expanded: false,
          parentId: pointId,
          children: [],
          x: 0,
          y: 0
        })
      })
      mod.children.push(point)
    })
    root.children.push(mod)
  })

  let visibleCount = 0
  let overBudget = false

  function measure(node: MNode): number {
    visibleCount++
    const kids = node.kind === 'root' || node.expanded ? node.children : []
    const kept: MNode[] = []
    let total = 0
    for (const c of kids) {
      if (visibleCount >= MAX_NODES) {
        overBudget = true
        break
      }
      total += measure(c)
      kept.push(c)
    }
    node.kept = kept
    if (!kept.length) {
      node.span = undefined
      return node.h
    }
    const span = total + (kept.length - 1) * V_GAP
    node.span = span
    return Math.max(node.h, span)
  }

  const nodes: MNode[] = []
  const edges: { from: MNode; to: MNode; key: string }[] = []
  const byId = new Map<string, MNode>()

  function place(node: MNode, x: number, top: number) {
    const band = node.span !== undefined ? Math.max(node.h, node.span) : node.h
    node.x = x
    node.y = top + (band - node.h) / 2
    nodes.push(node)
    byId.set(node.id, node)
    const kids = node.kept ?? []
    if (!kids.length) return
    const childTop = top + (band - (node.span ?? band)) / 2
    let cy = childTop
    for (const c of kids) {
      const cband = c.span !== undefined ? Math.max(c.h, c.span) : c.h
      place(c, x + node.w + H_GAP, cy)
      edges.push({ from: node, to: c, key: node.id + '->' + c.id })
      cy += cband + V_GAP
    }
  }

  measure(root)
  place(root, PAD, PAD)

  let width = 0
  let height = 0
  nodes.forEach((n) => {
    if (n.x + n.w > width) width = n.x + n.w
    if (n.y + n.h > height) height = n.y + n.h
  })
  return { nodes, edges, byId, width: width + PAD, height: height + PAD, overBudget }
})

const chainIds = computed(() => {
  const set = new Set<string>()
  if (!selectedCaseNodeId.value) return set
  let cur = layout.value.byId.get(selectedCaseNodeId.value)
  while (cur) {
    set.add(cur.id)
    cur = cur.parentId ? layout.value.byId.get(cur.parentId) : undefined
  }
  return set
})

interface RenderedEdge {
  key: string
  d: string
  lit: boolean
}

const renderedEdges = computed<RenderedEdge[]>(() =>
  layout.value.edges.map((e) => {
    const x1 = e.from.x + e.from.w
    const y1 = e.from.y + e.from.h / 2
    const x2 = e.to.x
    const y2 = e.to.y + e.to.h / 2
    const c = Math.max(18, (x2 - x1) * 0.5)
    const d = 'M ' + x1 + ' ' + y1 + ' C ' + (x1 + c) + ' ' + y1 + ', ' + (x2 - c) + ' ' + y2 + ', ' + x2 + ' ' + y2
    return { key: e.key, d, lit: chainIds.value.has(e.to.id) }
  })
)

function prioColor(p?: string) {
  if (p === 'P0') return '#f56c6c'
  if (p === 'P1') return '#e6a23c'
  return '#909399'
}

function truncate(value: string, max: number) {
  const v = value || ''
  return v.length > max ? v.slice(0, max - 1) + '…' : v
}

function pointText(n: MNode) {
  const summary = truncate(n.sub || '', 15)
  return summary ? n.label + ' · ' + summary : n.label
}

function toggleText(n: MNode) {
  if (!n.expandable) return ''
  if (n.expanded) return '−'
  return n.kind === 'module' ? '+' + n.children.length + ' 点' : '+' + n.children.length + ' 条'
}

function nodeClass(n: MNode) {
  return ['mm-rect', 'k-' + n.kind, { selected: n.id === selectedCaseNodeId.value, lit: chainIds.value.has(n.id) }]
}

function onNodeClick(n: MNode) {
  if (dragMoved) return
  if (n.kind === 'case' && n.caseItem) {
    emit('select-case', n.caseItem.id)
    return
  }
  if (!n.expandable) return
  const next = !isExpanded(n.id)
  expandedIds.value = { ...expandedIds.value, [n.id]: next }
  if (next) {
    nextTick(() => centerOn(n.id))
  }
}

function centerOn(id: string) {
  const node = layout.value.byId.get(id)
  const el = container.value
  if (!node || !el || !el.clientWidth) return
  const s = Math.max(scale.value, 0.85)
  scale.value = s
  tx.value = el.clientWidth / 2 - (node.x + node.w / 2) * s
  ty.value = el.clientHeight / 2 - (node.y + node.h / 2) * s
}

function expandAll() {
  let caseTotal = 0
  props.groups.forEach((g) => {
    g.pointGroups.forEach((pg) => {
      caseTotal += pg.cases.length
    })
  })
  const next: Record<string, boolean> = {}
  if (caseTotal > EXPAND_ALL_CASE_LIMIT) {
    // 用例太多：展开到需求点层级，避免一次渲染上千个用例节点
    props.groups.forEach((g) => {
      next['m:' + g.module] = true
    })
    expandedIds.value = next
    showNotice('共 ' + caseTotal + ' 条用例，已展开到需求点层级；点击某个需求点可展开它的用例')
  } else {
    props.groups.forEach((g) => {
      next['m:' + g.module] = true
      g.pointGroups.forEach((pg) => {
        next['p:' + g.module + ':' + pg.pointId] = true
      })
    })
    expandedIds.value = next
  }
  nextTick(() => autoFrame())
}

function collapseToModules() {
  const next: Record<string, boolean> = {}
  props.groups.forEach((g) => {
    next['m:' + g.module] = false
  })
  expandedIds.value = next
  nextTick(() => autoFrame())
}


let hasFitted = false

function fit() {
  const el = container.value
  if (!el) return
  const cw = el.clientWidth
  const ch = el.clientHeight
  const { width, height } = layout.value
  if (!cw || !ch || !width || !height) return
  const raw = Math.min(cw / width, ch / height)
  const s = Math.max(0.06, Math.min(raw, 1))
  scale.value = s
  tx.value = (cw - width * s) / 2
  ty.value = Math.max(8, (ch - height * s) / 2)
  hasFitted = true
}

// 自动取景：节点少时完整适应画布；节点多到整图不可读时，按可读比例聚焦根节点附近
function autoFrame() {
  const el = container.value
  if (!el) return
  const cw = el.clientWidth
  const ch = el.clientHeight
  const { width, height, nodes, byId } = layout.value
  if (!cw || !ch || !width || !height || !nodes.length) return
  const raw = Math.min(cw / width, ch / height)
  if (raw >= 0.45) {
    fit()
    return
  }
  const root = byId.get('root')
  const s = 0.85
  scale.value = s
  if (root) {
    tx.value = 48 - root.x * s
    ty.value = ch / 2 - (root.y + root.h / 2) * s
  } else {
    tx.value = (cw - width * s) / 2
    ty.value = 12
  }
  hasFitted = true
}

function zoomBy(factor: number) {
  const el = container.value
  if (!el) return
  const cx = el.clientWidth / 2
  const cy = el.clientHeight / 2
  const old = scale.value
  const next = Math.min(2.2, Math.max(0.05, old * factor))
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
  const next = Math.min(2.2, Math.max(0.05, old * (ev.deltaY < 0 ? 1.12 : 1 / 1.12)))
  tx.value = mx - (mx - tx.value) * (next / old)
  ty.value = my - (my - ty.value) * (next / old)
  scale.value = next
}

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

function toggleFullscreen() {
  fullscreen.value = !fullscreen.value
  nextTick(() => setTimeout(() => autoFrame(), 80))
}

function onKeydown(ev: KeyboardEvent) {
  if (ev.key === 'Escape' && fullscreen.value) toggleFullscreen()
}

let resizeObserver: ResizeObserver | null = null

function measureViewport() {
  const el = container.value
  if (!el) return
  viewW.value = el.clientWidth
  viewH.value = el.clientHeight
}

watch(
  () => props.groups,
  () => {
    hasFitted = false
    nextTick(() => {
      setTimeout(() => {
        measureViewport()
        autoFrame()
      }, 30)
    })
  }
)

// 进入 / 退出筛选时清掉手动展开状态，让筛选结果自动展开到用例
watch(
  () => props.filtering,
  () => {
    expandedIds.value = {}
    nextTick(() => {
      setTimeout(() => {
        measureViewport()
        autoFrame()
      }, 30)
    })
  }
)

watch(
  () => props.selectedCaseId,
  (id) => {
    if (!id) return
    // 让选中的用例节点位于可视区域（节点存在时）
    nextTick(() => {
      const node = layout.value.byId.get('c:' + id)
      if (!node) return
      const el = container.value
      if (!el || !el.clientWidth) return
      const s = scale.value
      const screenX = node.x * s + tx.value
      const screenY = node.y * s + ty.value
      if (screenX < 0 || screenX > el.clientWidth - 80 || screenY < 0 || screenY > el.clientHeight - 40) {
        centerOn(node.id)
      }
    })
  }
)

onMounted(() => {
  measureViewport()
  nextTick(() => autoFrame())
  window.addEventListener('keydown', onKeydown)
  if (container.value && typeof ResizeObserver !== 'undefined') {
    resizeObserver = new ResizeObserver(() => {
      measureViewport()
      if (!hasFitted && container.value?.clientWidth) autoFrame()
    })
    resizeObserver.observe(container.value)
  }
})

onBeforeUnmount(() => {
  onMouseUp()
  window.removeEventListener('keydown', onKeydown)
  resizeObserver?.disconnect()
  resizeObserver = null
  if (noticeTimer) window.clearTimeout(noticeTimer)
})

watchEffect(() => {
  drawMinimap()
})

function drawMinimap() {
  const cv = minimapRef.value
  if (!cv) return
  const g = cv.getContext('2d')
  if (!g) return
  const W = cv.width
  const H = cv.height
  g.clearRect(0, 0, W, H)
  g.fillStyle = '#111827'
  g.fillRect(0, 0, W, H)
  const { nodes, width, height } = layout.value
  if (!width || !height) return
  const s = Math.min((W - 12) / width, (H - 12) / height)
  const ox = (W - width * s) / 2
  const oy = (H - height * s) / 2
  nodes.forEach((n) => {
    if (n.kind === 'case') {
      g.fillStyle = '#d7dee8'
    } else if (n.kind === 'point') {
      g.fillStyle = '#9db0c9'
    } else if (n.kind === 'module') {
      g.fillStyle = '#d9a273'
    } else {
      g.fillStyle = '#f3f4f6'
    }
    g.fillRect(ox + n.x * s, oy + n.y * s, Math.max(1, n.w * s), Math.max(1, n.h * s))
  })
  // 当前视口
  if (viewW.value && viewH.value) {
    const vx = -tx.value / scale.value
    const vy = -ty.value / scale.value
    const vw = viewW.value / scale.value
    const vh = viewH.value / scale.value
    g.strokeStyle = 'rgba(255, 255, 255, 0.85)'
    g.lineWidth = 1
    g.strokeRect(ox + vx * s, oy + vy * s, vw * s, vh * s)
  }
}
</script>

<template>
  <div ref="wrap" class="mm-wrap" :class="{ fullscreen }">
    <div class="mm-toolbar">
      <el-button size="small" :icon="Expand" @click="expandAll">展开全部</el-button>
      <el-button size="small" :icon="Fold" @click="collapseToModules">收起到模块</el-button>
      <el-button size="small" :icon="Aim" @click="fit">适应视图</el-button>
      <el-button size="small" :icon="FullScreen" @click="toggleFullscreen">{{ fullscreen ? '退出全屏' : '全屏' }}</el-button>
      <span class="mm-hint">点击用例节点查看右侧详情 · 点击模块/需求点展开或收起 · 滚轮缩放 · 拖动平移</span>
    </div>

    <div class="mm-canvas-box">
      <div
        ref="container"
        class="mm-canvas"
        @mousedown="onMouseDown"
        @wheel.prevent="onWheel"
      >
        <div v-if="!layout.nodes.length" class="mm-empty">没有可展示的用例</div>
        <svg v-else class="mm-svg" width="100%" height="100%">
          <g :transform="'translate(' + tx + ' ' + ty + ') scale(' + scale + ')'">
            <g class="mm-edges">
              <path
                v-for="e in renderedEdges"
                :key="e.key"
                :d="e.d"
                fill="none"
                :stroke="e.lit ? '#409eff' : '#d8dde4'"
                :stroke-width="e.lit ? 1.8 : 1.2"
              />
            </g>
            <g
              v-for="n in layout.nodes"
              :key="n.id"
              :transform="'translate(' + n.x + ' ' + n.y + ')'"
              class="mm-node"
              @click.stop="onNodeClick(n)"
            >
              <rect :width="n.w" :height="n.h" :rx="n.kind === 'root' ? 12 : 8" :class="nodeClass(n)" />

              <template v-if="n.kind === 'root'">
                <text x="16" y="24" class="mm-root-title">{{ n.label }}</text>
                <text x="16" y="41" class="mm-root-sub">共 {{ n.count }} 条用例</text>
              </template>

              <template v-else-if="n.kind === 'module'">
                <text x="14" y="19" class="mm-node-title">{{ truncate(n.label, 11) }}</text>
                <text x="14" y="34" class="mm-node-meta">{{ n.sub }} · {{ n.count }} 条用例</text>
                <text :x="n.w - 12" y="27" text-anchor="end" class="mm-toggle">{{ toggleText(n) }}</text>
              </template>

              <template v-else-if="n.kind === 'point'">
                <text x="12" y="24" class="mm-point-text">{{ truncate(pointText(n), 24) }}</text>
                <text :x="n.w - 10" y="24" text-anchor="end" class="mm-toggle">{{ toggleText(n) }}</text>
              </template>

              <template v-else-if="n.caseItem">
                <text x="12" y="21" class="mm-case-title">{{ truncate(n.label, 23) }}</text>
                <text x="12" y="40" class="mm-case-meta">
                  <tspan :fill="prioColor(n.caseItem.priority)" font-weight="600">{{ n.caseItem.priority }}</tspan>
                  <tspan dx="6">{{ (n.caseItem.steps || []).length }} 步 · {{ n.caseItem.pointId }}</tspan>
                </text>
              </template>
            </g>
          </g>
        </svg>

        <div v-if="layout.nodes.length > 20 && scale < 0.4" class="mm-scale-tip">
          节点较多，当前为全貌视图：滚轮放大、拖动平移或用上方搜索筛选模块
        </div>
        <div v-if="notice" class="mm-notice">{{ notice }}</div>
        <div v-if="layout.overBudget" class="mm-budget">节点过多，仅展示前 {{ MAX_NODES }} 个，请用搜索 / 筛选缩小范围</div>

        <div class="mm-zoom">
          <button type="button" class="mm-zoom-btn" title="放大" @click.stop="zoomBy(1.2)">
            <el-icon><ZoomIn /></el-icon>
          </button>
          <button type="button" class="mm-zoom-btn" title="缩小" @click.stop="zoomBy(1 / 1.2)">
            <el-icon><ZoomOut /></el-icon>
          </button>
          <button type="button" class="mm-zoom-btn" title="适应视图" @click.stop="fit">
            <el-icon><Aim /></el-icon>
          </button>
        </div>

        <canvas ref="minimapRef" class="mm-minimap" width="180" height="104"></canvas>
      </div>
    </div>
  </div>
</template>

<style scoped>
.mm-wrap {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.mm-wrap.fullscreen {
  position: fixed;
  inset: 0;
  z-index: 2500;
  background: #fafbfc;
  padding: 12px 16px;
  box-sizing: border-box;
}

.mm-toolbar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.mm-hint {
  margin-left: 4px;
  font-size: 12px;
  color: #a8abb2;
}

.mm-canvas-box {
  border: 1px solid #ebeef5;
  border-radius: 6px;
  overflow: hidden;
  background: #fbfcfe;
}

.mm-wrap.fullscreen .mm-canvas-box {
  flex: 1 1 auto;
  min-height: 0;
}

.mm-canvas {
  position: relative;
  width: 100%;
  height: 620px;
  cursor: grab;
  user-select: none;
  overflow: hidden;
  background-image: radial-gradient(#e3e8ef 1px, transparent 1px);
  background-size: 18px 18px;
}

.mm-wrap.fullscreen .mm-canvas {
  height: 100%;
}

.mm-canvas:active {
  cursor: grabbing;
}

.mm-svg {
  display: block;
}

.mm-empty {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 13px;
  color: #909399;
}

.mm-node {
  cursor: pointer;
}

.mm-rect {
  fill: #ffffff;
  stroke: #dcdfe6;
  stroke-width: 1.2;
}

.mm-rect.k-root {
  fill: #35435a;
  stroke: #35435a;
}

.mm-rect.k-module {
  fill: #ffffff;
  stroke: #d5dbe5;
}

.mm-rect.k-point {
  fill: #f7f9fc;
  stroke: #dfe5ee;
}

.mm-rect.k-case {
  fill: #ffffff;
  stroke: #e3e8f0;
}

.mm-node:hover .mm-rect {
  stroke: #a0cfff;
}

.mm-rect.lit {
  stroke: #b3d8ff;
}

.mm-rect.selected {
  fill: #ecf5ff;
  stroke: #409eff;
  stroke-width: 2;
}

.mm-root-title {
  font-size: 14px;
  font-weight: 600;
  fill: #ffffff;
}

.mm-root-sub {
  font-size: 11px;
  fill: rgba(255, 255, 255, 0.8);
}

.mm-node-title {
  font-size: 13px;
  font-weight: 600;
  fill: #303133;
}

.mm-node-meta {
  font-size: 11px;
  fill: #909399;
}

.mm-point-text {
  font-size: 12px;
  fill: #606266;
}

.mm-toggle {
  font-size: 11px;
  fill: #a8abb2;
}

.mm-case-title {
  font-size: 12px;
  font-weight: 600;
  fill: #303133;
}

.mm-case-meta {
  font-size: 11px;
  fill: #909399;
}

.mm-notice {
  position: absolute;
  top: 10px;
  left: 50%;
  transform: translateX(-50%);
  padding: 5px 12px;
  border-radius: 4px;
  background: #fdf6ec;
  border: 1px solid #f5dab1;
  color: #b88230;
  font-size: 12px;
  pointer-events: none;
}

.mm-scale-tip {
  position: absolute;
  left: 50%;
  bottom: 14px;
  transform: translateX(-50%);
  padding: 4px 12px;
  border-radius: 4px;
  background: rgba(255, 255, 255, 0.92);
  border: 1px solid #ebeef5;
  color: #909399;
  font-size: 12px;
  pointer-events: none;
}

.mm-budget {
  position: absolute;
  top: 10px;
  right: 12px;
  padding: 4px 10px;
  border-radius: 4px;
  background: #fef0f0;
  border: 1px solid #fbc4c4;
  color: #f56c6c;
  font-size: 12px;
}

.mm-zoom {
  position: absolute;
  left: 12px;
  bottom: 12px;
  display: flex;
  flex-direction: column;
  border: 1px solid #dcdfe6;
  border-radius: 6px;
  overflow: hidden;
  background: #fff;
  box-shadow: 0 1px 4px rgba(0, 0, 0, 0.08);
}

.mm-zoom-btn {
  width: 28px;
  height: 28px;
  border: none;
  background: #fff;
  color: #606266;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.mm-zoom-btn + .mm-zoom-btn {
  border-top: 1px solid #ebeef5;
}

.mm-zoom-btn:hover {
  color: #409eff;
  background: #f5f7fa;
}

.mm-minimap {
  position: absolute;
  right: 12px;
  bottom: 12px;
  width: 180px;
  height: 104px;
  border-radius: 6px;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.25);
  pointer-events: none;
}
</style>
