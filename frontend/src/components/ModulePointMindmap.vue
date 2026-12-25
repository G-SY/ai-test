<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch, watchEffect } from 'vue'
import { Aim, Close, Expand, Fold, FullScreen, ZoomIn, ZoomOut } from '@element-plus/icons-vue'
import type { ModuleLegend, ModuleTopology, RequirementPoint, TestCaseItem } from '@/api/testcase'

const props = defineProps<{
  modules: ModuleLegend[]
  points: RequirementPoint[]
  cases?: TestCaseItem[]
  topology?: ModuleTopology | null
  keyword?: string
  focusModule?: string
}>()

const emit = defineEmits<{ (e: 'focus-module', module: string): void }>()

const H_GAP = 54
const V_GAP = 12
const PAD = 32
const MAX_NODES = 2500
const EXPAND_ALL_POINT_LIMIT = 1500
const DEFAULT_DOMAIN = '未分领域'

const typeColors: Record<string, string> = {
  数据依赖: '#409eff',
  流程前置: '#e6a23c',
  权限依赖: '#f56c6c',
  通知依赖: '#9b59b6',
  基础支撑: '#67c23a',
  引用依赖: '#909399',
  关联依赖: '#a0a4ab'
}

function colorOf(type: string) {
  return typeColors[type] ?? '#909399'
}

interface MNode {
  id: string
  kind: 'root' | 'domain' | 'module' | 'point'
  label: string
  sub?: string
  module?: string
  domain?: string
  point?: RequirementPoint
  w: number
  h: number
  expandable: boolean
  expanded: boolean
  parentId?: string
  children: MNode[]
  kept?: MNode[]
  span?: number
  x: number
  y: number
}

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
const selectedModule = ref('')
const selectedPointId = ref('')
let noticeTimer: number | undefined

const kw = computed(() => (props.keyword || '').trim().toLowerCase())
const filtering = computed(() => !!kw.value)

const topologyNodes = computed<Record<string, { module: string; abbr: string; summary: string; pointCount: number }>>(() => {
  const map: Record<string, { module: string; abbr: string; summary: string; pointCount: number }> = {}
  ;(props.topology?.nodes ?? []).forEach((n) => {
    map[n.module] = n
  })
  return map
})

const pointsByModule = computed<Record<string, RequirementPoint[]>>(() => {
  const map: Record<string, RequirementPoint[]> = {}
  props.points.forEach((p) => {
    if (!map[p.module]) map[p.module] = []
    map[p.module].push(p)
  })
  return map
})

const caseCountByModule = computed<Record<string, number>>(() => {
  const map: Record<string, number> = {}
  const pointModule: Record<string, string> = {}
  props.points.forEach((p) => {
    pointModule[p.id] = p.module
  })
  ;(props.cases ?? []).forEach((c) => {
    const module = pointModule[c.pointId] ?? c.module ?? ''
    if (module) map[module] = (map[module] ?? 0) + 1
  })
  return map
})

const caseCountByPoint = computed<Record<string, number>>(() => {
  const map: Record<string, number> = {}
  ;(props.cases ?? []).forEach((c) => {
    map[c.pointId] = (map[c.pointId] ?? 0) + 1
  })
  return map
})

const depCountByModule = computed<Record<string, number>>(() => {
  const map: Record<string, number> = {}
  ;(props.topology?.edges ?? []).forEach((e) => {
    map[e.from] = (map[e.from] ?? 0) + 1
    map[e.to] = (map[e.to] ?? 0) + 1
  })
  return map
})

function domainOfLegend(legend: ModuleLegend) {
  return (legend.domain || '').trim() || DEFAULT_DOMAIN
}

interface AllDomain {
  domain: string
  modules: ModuleLegend[]
}

const allDomains = computed<AllDomain[]>(() => {
  const list: ModuleLegend[] = [...props.modules]
  const known = new Set(list.map((m) => m.module))
  ;(props.topology?.nodes ?? []).forEach((n) => {
    if (!known.has(n.module)) {
      known.add(n.module)
      list.push({ module: n.module, abbr: n.abbr, domain: '' })
    }
  })
  const domains: AllDomain[] = []
  const byName = new Map<string, AllDomain>()
  list.forEach((legend) => {
    if (!legend || !legend.module) return
    const name = domainOfLegend(legend)
    let d = byName.get(name)
    if (!d) {
      d = { domain: name, modules: [] }
      byName.set(name, d)
      domains.push(d)
    }
    d.modules.push(legend)
  })
  return domains
})

function pointMatched(p: RequirementPoint, k: string) {
  return (
    (p.id || '').toLowerCase().includes(k) ||
    (p.summary || '').toLowerCase().includes(k) ||
    (p.sourceQuote || '').toLowerCase().includes(k)
  )
}

interface FilteredModule {
  legend: ModuleLegend
  points: RequirementPoint[]
}

interface FilteredDomain {
  domain: string
  modules: FilteredModule[]
  totalPoints: number
}

const filteredDomains = computed<FilteredDomain[]>(() => {
  const k = kw.value
  const out: FilteredDomain[] = []
  allDomains.value.forEach((d) => {
    const domainHit = !!k && d.domain.toLowerCase().includes(k)
    const mods: FilteredModule[] = []
    d.modules.forEach((legend) => {
      const pts = pointsByModule.value[legend.module] ?? []
      const summary = topologyNodes.value[legend.module]?.summary ?? ''
      const modHit =
        !!k &&
        (domainHit ||
          legend.module.toLowerCase().includes(k) ||
          (legend.abbr || '').toLowerCase().includes(k) ||
          summary.toLowerCase().includes(k))
      const matchedPoints = !k || modHit ? pts : pts.filter((p) => pointMatched(p, k))
      if (!k || modHit || matchedPoints.length) {
        mods.push({ legend, points: !k || modHit ? pts : matchedPoints })
      }
    })
    if (mods.length) {
      out.push({ domain: d.domain, modules: mods, totalPoints: mods.reduce((sum, m) => sum + m.points.length, 0) })
    }
  })
  return out
})

function isExpanded(id: string) {
  const v = expandedIds.value[id]
  if (v !== undefined) return v
  return !!kw.value
}

function showNotice(msg: string) {
  notice.value = msg
  if (noticeTimer) window.clearTimeout(noticeTimer)
  noticeTimer = window.setTimeout(() => {
    notice.value = ''
  }, 4000)
}

function truncate(value: string, max: number) {
  const v = value || ''
  return v.length > max ? v.slice(0, max - 1) + '…' : v
}

function pointText(n: MNode) {
  const summary = truncate(n.sub || '', 19)
  return summary ? n.label + ' · ' + summary : n.label
}

function toggleText(n: MNode) {
  if (!n.expandable) return ''
  if (n.expanded) return '−'
  return n.kind === 'domain' ? '+' + n.children.length + ' 模块' : '+' + n.children.length + ' 点'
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
  const totalModules = filteredDomains.value.reduce((s, d) => s + d.modules.length, 0)
  const totalPoints = filteredDomains.value.reduce((s, d) => s + d.totalPoints, 0)
  const root: MNode = {
    id: 'root',
    kind: 'root',
    label: '需求点拆分',
    sub: filteredDomains.value.length + ' 领域 · ' + totalModules + ' 模块 · ' + totalPoints + ' 需求点',
    w: 214,
    h: 56,
    expandable: false,
    expanded: true,
    children: [],
    x: 0,
    y: 0
  }
  filteredDomains.value.forEach((d) => {
    const domainId = 'd:' + d.domain
    const domainNode: MNode = {
      id: domainId,
      kind: 'domain',
      label: d.domain,
      sub: d.modules.length + ' 模块 · ' + d.totalPoints + ' 需求点',
      domain: d.domain,
      w: 220,
      h: 46,
      expandable: d.modules.length > 0,
      expanded: isExpanded(domainId),
      parentId: 'root',
      children: [],
      x: 0,
      y: 0
    }
    d.modules.forEach((m) => {
      const moduleId = 'm:' + m.legend.module
      const pts = m.points
      const depCount = depCountByModule.value[m.legend.module] ?? 0
      const sub =
        (m.legend.abbr || '') +
        ' · ' +
        pts.length +
        ' 点 · ' +
        (caseCountByModule.value[m.legend.module] ?? 0) +
        ' 例' +
        (depCount ? ' · 关联 ' + depCount : '')
      const modNode: MNode = {
        id: moduleId,
        kind: 'module',
        label: m.legend.module,
        sub,
        module: m.legend.module,
        domain: d.domain,
        w: 264,
        h: 46,
        expandable: pts.length > 0,
        expanded: isExpanded(moduleId),
        parentId: domainId,
        children: [],
        x: 0,
        y: 0
      }
      pts.forEach((p) => {
        modNode.children.push({
          id: 'p:' + p.id,
          kind: 'point',
          label: p.id,
          sub: p.summary,
          module: m.legend.module,
          domain: d.domain,
          point: p,
          w: 320,
          h: 38,
          expandable: false,
          expanded: false,
          parentId: moduleId,
          children: [],
          x: 0,
          y: 0
        })
      })
      domainNode.children.push(modNode)
    })
    root.children.push(domainNode)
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
    let cy = top + (band - (node.span ?? band)) / 2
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

interface RenderedEdge {
  key: string
  d: string
}

const renderedEdges = computed<RenderedEdge[]>(() =>
  layout.value.edges.map((e) => {
    const x1 = e.from.x + e.from.w
    const y1 = e.from.y + e.from.h / 2
    const x2 = e.to.x
    const y2 = e.to.y + e.to.h / 2
    const c = Math.max(18, (x2 - x1) * 0.5)
    const d = 'M ' + x1 + ' ' + y1 + ' C ' + (x1 + c) + ' ' + y1 + ', ' + (x2 - c) + ' ' + y2 + ', ' + x2 + ' ' + y2
    return { key: e.key, d }
  })
)

interface DepDraw {
  key: string
  d: string
  color: string
  type: string
  reason: string
  from: string
  to: string
  colorKey: string
}

// 选中模块时，画出它与上下游模块的依赖关系弧线（只画当前可见模块，被折叠的可在右侧详情里点到「依赖拓扑」查看）
const depEdges = computed<DepDraw[]>(() => {
  const sel = selectedModule.value
  if (!sel) return []
  const byId = layout.value.byId
  const anchor = byId.get('m:' + sel)
  if (!anchor) return []
  const out: DepDraw[] = []
  ;(props.topology?.edges ?? []).forEach((e, i) => {
    let otherName = ''
    if (e.from === sel) otherName = e.to
    else if (e.to === sel) otherName = e.from
    if (!otherName) return
    const other = byId.get('m:' + otherName)
    if (!other) return
    const x1 = anchor.x + anchor.w
    const y1 = anchor.y + anchor.h / 2
    const x2 = other.x + other.w
    const y2 = other.y + other.h / 2
    const bulge = Math.max(70, Math.min(160, Math.abs(y2 - y1) * 0.22 + 70))
    const d = 'M ' + x1 + ' ' + y1 + ' C ' + (x1 + bulge) + ' ' + y1 + ', ' + (x2 + bulge) + ' ' + y2 + ', ' + x2 + ' ' + y2
    out.push({
      key: e.from + '->' + e.to + '#' + i,
      d,
      color: colorOf(e.type),
      type: e.type,
      reason: e.reason,
      from: e.from,
      to: e.to,
      colorKey: colorOf(e.type).replace('#', '')
    })
  })
  return out
})

const depLegend = computed(() => {
  const seen: string[] = []
  ;(props.topology?.edges ?? []).forEach((e) => {
    if (!seen.includes(e.type)) seen.push(e.type)
  })
  return seen
})

const detailOpen = computed(() => !!selectedModule.value || !!selectedPointId.value)
const selectedKind = computed<'module' | 'point' | ''>(() =>
  selectedPointId.value ? 'point' : selectedModule.value ? 'module' : ''
)

const selectedPointData = computed<RequirementPoint | null>(() => {
  if (!selectedPointId.value) return null
  return props.points.find((p) => p.id === selectedPointId.value) ?? null
})

const selectedPointDomain = computed(() => {
  const p = selectedPointData.value
  if (!p) return DEFAULT_DOMAIN
  const legend = props.modules.find((m) => m.module === p.module)
  return legend ? domainOfLegend(legend) : DEFAULT_DOMAIN
})

const moduleInfo = computed(() => {
  const name = selectedModule.value
  if (!name) return null
  const legend = props.modules.find((m) => m.module === name)
  const pts = pointsByModule.value[name] ?? []
  const topoNode = topologyNodes.value[name]
  const upstream = (props.topology?.edges ?? [])
    .filter((e) => e.to === name)
    .map((e) => ({ module: e.from, type: e.type, reason: e.reason }))
  const downstream = (props.topology?.edges ?? [])
    .filter((e) => e.from === name)
    .map((e) => ({ module: e.to, type: e.type, reason: e.reason }))
  return {
    module: name,
    abbr: legend?.abbr ?? topoNode?.abbr ?? '',
    domain: legend ? domainOfLegend(legend) : DEFAULT_DOMAIN,
    summary: topoNode?.summary || (pts.length ? '共 ' + pts.length + ' 个需求点' : '暂无需求点'),
    pointCount: pts.length,
    caseCount: caseCountByModule.value[name] ?? 0,
    points: pts,
    upstream,
    downstream
  }
})

function selectModule(module: string, ensureVisible = false) {
  selectedPointId.value = ''
  selectedModule.value = module
  if (ensureVisible) {
    const legend = props.modules.find((m) => m.module === module)
    const domain = legend ? domainOfLegend(legend) : DEFAULT_DOMAIN
    expandedIds.value = {
      ...expandedIds.value,
      ['d:' + domain]: true,
      ['m:' + module]: true
    }
    nextTick(() => setTimeout(() => centerOn('m:' + module), 40))
  }
}

function selectPoint(p: RequirementPoint) {
  selectedModule.value = p.module
  selectedPointId.value = p.id
}

function closeDetail() {
  selectedModule.value = ''
  selectedPointId.value = ''
}

function nodeClass(n: MNode) {
  return [
    'mp-rect',
    'k-' + n.kind,
    {
      selectedModule: n.kind === 'module' && n.module === selectedModule.value,
      selectedPoint: n.kind === 'point' && n.point && n.point.id === selectedPointId.value
    }
  ]
}

function onNodeClick(n: MNode) {
  if (dragMoved) return
  if (n.kind === 'root') return
  if (n.kind === 'point' && n.point) {
    selectPoint(n.point)
    return
  }
  if (n.kind === 'module' && n.module) {
    selectedPointId.value = ''
    selectedModule.value = n.module
    if (n.expandable) {
      const next = !isExpanded(n.id)
      expandedIds.value = { ...expandedIds.value, [n.id]: next }
    }
    return
  }
  if (n.kind === 'domain') {
    if (!n.expandable) return
    const next = !isExpanded(n.id)
    expandedIds.value = { ...expandedIds.value, [n.id]: next }
    if (next) {
      nextTick(() => centerOn(n.id))
    }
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

function expandAll() {
  const totalPoints = filteredDomains.value.reduce((s, d) => s + d.totalPoints, 0)
  const next: Record<string, boolean> = {}
  filteredDomains.value.forEach((d) => {
    next['d:' + d.domain] = true
    if (totalPoints <= EXPAND_ALL_POINT_LIMIT) {
      d.modules.forEach((m) => {
        next['m:' + m.legend.module] = true
      })
    }
  })
  expandedIds.value = next
  if (totalPoints > EXPAND_ALL_POINT_LIMIT) {
    showNotice('共 ' + totalPoints + ' 个需求点，已展开到模块层级；点击某个模块可展开它的需求点')
  }
  nextTick(() => autoFrame())
}

function collapseToDomains() {
  const next: Record<string, boolean> = {}
  filteredDomains.value.forEach((d) => {
    next['d:' + d.domain] = false
  })
  expandedIds.value = next
  nextTick(() => autoFrame())
}

function measureViewport() {
  const el = container.value
  if (!el) return
  viewW.value = el.clientWidth
  viewH.value = el.clientHeight
}

watch(
  () => props.keyword,
  () => {
    hasFitted = false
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
  () => props.modules,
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

watch(
  () => props.focusModule,
  (module) => {
    if (!module) return
    selectModule(module, true)
  }
)

let resizeObserver: ResizeObserver | null = null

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
    if (n.kind === 'point') g.fillStyle = '#d7dee8'
    else if (n.kind === 'module') g.fillStyle = '#9db0c9'
    else if (n.kind === 'domain') g.fillStyle = '#d9a273'
    else g.fillStyle = '#f3f4f6'
    g.fillRect(ox + n.x * s, oy + n.y * s, Math.max(1, n.w * s), Math.max(1, n.h * s))
  })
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
  <div class="mp-wrap" :class="{ fullscreen }">
    <div class="mp-toolbar">
      <el-button size="small" :icon="Expand" @click="expandAll">展开全部</el-button>
      <el-button size="small" :icon="Fold" @click="collapseToDomains">收起到业务领域</el-button>
      <el-button size="small" :icon="Aim" @click="fit">适应视图</el-button>
      <el-button size="small" :icon="FullScreen" @click="toggleFullscreen">{{ fullscreen ? '退出全屏' : '全屏' }}</el-button>
      <span class="mp-hint">点击业务领域 / 模块展开或收起 · 点击模块查看职责、依赖关联与需求点 · 滚轮缩放 · 拖动平移</span>
    </div>

    <div v-if="depLegend.length" class="mp-legend">
      <span class="mp-legend-title">模块依赖（点击模块高亮）：</span>
      <span v-for="t in depLegend" :key="t" class="mp-legend-item">
        <i class="mp-legend-dot" :style="{ background: colorOf(t) }"></i>{{ t }}
      </span>
    </div>

    <div class="mp-body">
      <div class="mp-canvas-box">
        <div ref="container" class="mp-canvas" @mousedown="onMouseDown" @wheel.prevent="onWheel">
          <div v-if="!filteredDomains.length" class="mp-empty">没有匹配的模块或需求点</div>
          <svg v-else class="mp-svg" width="100%" height="100%">
            <defs>
              <marker
                v-for="t in depLegend"
                :id="'mp-arrow-' + colorOf(t).replace('#', '')"
                :key="'mp-mk-' + t"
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
              <g class="mp-edges">
                <path v-for="e in renderedEdges" :key="e.key" :d="e.d" fill="none" stroke="#d8dde4" stroke-width="1.2" />
              </g>
              <g v-if="depEdges.length" class="mp-dep-edges">
                <path
                  v-for="e in depEdges"
                  :key="e.key"
                  :d="e.d"
                  fill="none"
                  :stroke="e.color"
                  stroke-width="1.6"
                  stroke-dasharray="5 4"
                  :marker-end="'url(#mp-arrow-' + e.colorKey + ')'"
                >
                  <title>{{ e.from }} → {{ e.to }}（{{ e.type }}）{{ e.reason }}</title>
                </path>
              </g>
              <g
                v-for="n in layout.nodes"
                :key="n.id"
                :transform="'translate(' + n.x + ' ' + n.y + ')'"
                class="mp-node"
                @click.stop="onNodeClick(n)"
              >
                <rect :width="n.w" :height="n.h" :rx="n.kind === 'root' ? 12 : 8" :class="nodeClass(n)" />

                <template v-if="n.kind === 'root'">
                  <text x="16" y="25" class="mp-root-title">{{ n.label }}</text>
                  <text x="16" y="43" class="mp-root-sub">{{ n.sub }}</text>
                </template>

                <template v-else-if="n.kind === 'domain'">
                  <text x="14" y="19" class="mp-node-title">{{ truncate(n.label, 12) }}</text>
                  <text x="14" y="34" class="mp-node-meta">{{ n.sub }}</text>
                  <text :x="n.w - 12" y="27" text-anchor="end" class="mp-toggle">{{ toggleText(n) }}</text>
                </template>

                <template v-else-if="n.kind === 'module'">
                  <text x="14" y="19" class="mp-node-title">{{ truncate(n.label, 14) }}</text>
                  <text x="14" y="34" class="mp-node-meta">{{ truncate(n.sub || '', 30) }}</text>
                  <text :x="n.w - 12" y="27" text-anchor="end" class="mp-toggle">{{ toggleText(n) }}</text>
                </template>

                <template v-else>
                  <text x="12" y="24" class="mp-point-text">{{ truncate(pointText(n), 27) }}</text>
                </template>
              </g>
            </g>
          </svg>

          <div v-if="layout.nodes.length > 20 && scale < 0.4" class="mp-scale-tip">
            节点较多，当前为全貌视图：滚轮放大、拖动平移或用上方搜索筛选
          </div>
          <div v-if="notice" class="mp-notice">{{ notice }}</div>
          <div v-if="layout.overBudget" class="mp-budget">节点过多，仅展示前 {{ MAX_NODES }} 个，请用搜索 / 筛选缩小范围</div>

          <div class="mp-zoom">
            <button type="button" class="mp-zoom-btn" title="放大" @click.stop="zoomBy(1.2)">
              <el-icon><ZoomIn /></el-icon>
            </button>
            <button type="button" class="mp-zoom-btn" title="缩小" @click.stop="zoomBy(1 / 1.2)">
              <el-icon><ZoomOut /></el-icon>
            </button>
            <button type="button" class="mp-zoom-btn" title="适应视图" @click.stop="fit">
              <el-icon><Aim /></el-icon>
            </button>
          </div>

          <canvas ref="minimapRef" class="mp-minimap" width="180" height="104"></canvas>
        </div>
      </div>

      <!-- 点击节点后才出现的详情面板 -->
      <div v-if="detailOpen" class="mp-detail">
        <div class="mp-detail-bar">
          <span class="mp-detail-bar-title">{{ selectedKind === 'point' ? '需求点详情' : '模块详情' }}</span>
          <button type="button" class="mp-close-btn" title="关闭详情" @click="closeDetail">
            <el-icon><Close /></el-icon>
          </button>
        </div>
        <div class="mp-detail-body">
          <!-- 需求点详情 -->
          <template v-if="selectedKind === 'point' && selectedPointData">
            <div class="mpd-title">{{ selectedPointData.id }} · {{ selectedPointData.summary }}</div>
            <div class="mpd-tags">
              <el-tag size="small" type="info" effect="plain">{{ selectedPointDomain }}</el-tag>
              <el-tag size="small" effect="plain">{{ selectedPointData.module }}</el-tag>
              <el-tag size="small" type="success" effect="plain">
                {{ caseCountByPoint[selectedPointData.id] ?? 0 }} 条用例
              </el-tag>
            </div>
            <div class="mpd-section">
              <div class="mpd-label">来源原文</div>
              <div class="mpd-quote">{{ selectedPointData.sourceQuote || '-' }}</div>
            </div>
            <div class="mpd-section">
              <div class="mpd-label">所属模块</div>
              <el-button size="small" text type="primary" @click="selectModule(selectedPointData.module, true)">
                查看模块「{{ selectedPointData.module }}」的职责与依赖
              </el-button>
            </div>
          </template>

          <!-- 模块详情 -->
          <template v-else-if="moduleInfo">
            <div class="mpd-title">{{ moduleInfo.module }}</div>
            <div class="mpd-tags">
              <el-tag size="small" type="info" effect="plain">{{ moduleInfo.domain }}</el-tag>
              <el-tag v-if="moduleInfo.abbr" size="small" effect="plain">{{ moduleInfo.abbr }}</el-tag>
              <el-tag size="small" effect="plain">{{ moduleInfo.pointCount }} 个需求点</el-tag>
              <el-tag size="small" type="success" effect="plain">{{ moduleInfo.caseCount }} 条用例</el-tag>
            </div>
            <div class="mpd-section">
              <div class="mpd-label">模块职责</div>
              <div class="mpd-summary">{{ moduleInfo.summary }}</div>
            </div>

            <div v-if="moduleInfo.upstream.length || moduleInfo.downstream.length" class="mpd-section">
              <div class="mpd-label">关联模块（点击跳转到依赖拓扑）</div>
              <div v-if="moduleInfo.upstream.length" class="mpd-dep-row">
                <span class="mpd-dep-label">前置依赖（先测）：</span>
                <el-tooltip
                  v-for="d in moduleInfo.upstream"
                  :key="'mpd-up-' + d.module"
                  :content="d.type + '：' + d.reason"
                  placement="top"
                >
                  <span class="mpd-dep-chip up" @click="emit('focus-module', d.module)">
                    {{ d.module }}<em>{{ d.type }}</em>
                  </span>
                </el-tooltip>
              </div>
              <div v-if="moduleInfo.downstream.length" class="mpd-dep-row">
                <span class="mpd-dep-label">被依赖（后续）：</span>
                <el-tooltip
                  v-for="d in moduleInfo.downstream"
                  :key="'mpd-down-' + d.module"
                  :content="d.type + '：' + d.reason"
                  placement="top"
                >
                  <span class="mpd-dep-chip down" @click="emit('focus-module', d.module)">
                    {{ d.module }}<em>{{ d.type }}</em>
                  </span>
                </el-tooltip>
              </div>
            </div>

            <div class="mpd-section">
              <div class="mpd-label">需求点（{{ moduleInfo.points.length }}）</div>
              <div v-if="!moduleInfo.points.length" class="mpd-empty">暂无需求点</div>
              <div
                v-for="p in moduleInfo.points"
                :key="p.id"
                class="mpd-point"
                :class="{ active: p.id === selectedPointId }"
                @click="selectPoint(p)"
              >
                <div class="mpd-point-head">
                  <span class="mpd-point-id">{{ p.id }}</span>
                  <span class="mpd-point-summary">{{ p.summary }}</span>
                </div>
                <div class="mpd-point-quote">{{ p.sourceQuote }}</div>
              </div>
            </div>
          </template>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.mp-wrap {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.mp-wrap.fullscreen {
  position: fixed;
  inset: 0;
  z-index: 2500;
  background: #fafbfc;
  padding: 12px 16px;
  box-sizing: border-box;
}

.mp-toolbar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.mp-hint {
  margin-left: 4px;
  font-size: 12px;
  color: #a8abb2;
}

.mp-legend {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  font-size: 12px;
  color: #606266;
}

.mp-legend-title {
  color: #909399;
}

.mp-legend-item {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.mp-legend-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  display: inline-block;
}

.mp-body {
  display: flex;
  align-items: flex-start;
  gap: 12px;
}

.mp-wrap.fullscreen .mp-body {
  flex: 1 1 auto;
  min-height: 0;
  align-items: stretch;
}

.mp-canvas-box {
  flex: 1 1 auto;
  min-width: 0;
  border: 1px solid #ebeef5;
  border-radius: 6px;
  overflow: hidden;
  background: #fbfcfe;
}

.mp-wrap.fullscreen .mp-canvas-box {
  min-height: 0;
}

.mp-canvas {
  position: relative;
  width: 100%;
  height: 640px;
  cursor: grab;
  user-select: none;
  overflow: hidden;
  background-image: radial-gradient(#e3e8ef 1px, transparent 1px);
  background-size: 18px 18px;
}

.mp-wrap.fullscreen .mp-canvas {
  height: 100%;
}

.mp-canvas:active {
  cursor: grabbing;
}

.mp-svg {
  display: block;
}

.mp-empty {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 13px;
  color: #909399;
}

.mp-node {
  cursor: pointer;
}

.mp-rect {
  fill: #ffffff;
  stroke: #dcdfe6;
  stroke-width: 1.2;
}

.mp-rect.k-root {
  fill: #35435a;
  stroke: #35435a;
}

.mp-rect.k-domain {
  fill: #fff8ef;
  stroke: #f0d3ad;
}

.mp-rect.k-module {
  fill: #ffffff;
  stroke: #d5dbe5;
}

.mp-rect.k-point {
  fill: #f7f9fc;
  stroke: #dfe5ee;
}

.mp-node:hover .mp-rect {
  stroke: #a0cfff;
}

.mp-rect.selectedModule {
  fill: #ecf5ff;
  stroke: #409eff;
  stroke-width: 2;
}

.mp-rect.selectedPoint {
  fill: #ecf5ff;
  stroke: #409eff;
  stroke-width: 2;
}

.mp-root-title {
  font-size: 14px;
  font-weight: 600;
  fill: #ffffff;
}

.mp-root-sub {
  font-size: 11px;
  fill: rgba(255, 255, 255, 0.82);
}

.mp-node-title {
  font-size: 13px;
  font-weight: 600;
  fill: #303133;
}

.mp-node-meta {
  font-size: 11px;
  fill: #909399;
}

.mp-toggle {
  font-size: 11px;
  fill: #a8abb2;
}

.mp-point-text {
  font-size: 12px;
  fill: #606266;
}

.mp-scale-tip {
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

.mp-notice {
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

.mp-budget {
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

.mp-zoom {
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

.mp-zoom-btn {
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

.mp-zoom-btn + .mp-zoom-btn {
  border-top: 1px solid #ebeef5;
}

.mp-zoom-btn:hover {
  color: #409eff;
  background: #f5f7fa;
}

.mp-minimap {
  position: absolute;
  right: 12px;
  bottom: 12px;
  width: 180px;
  height: 104px;
  border-radius: 6px;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.25);
  pointer-events: none;
}

.mp-detail {
  flex: 0 0 380px;
  width: 380px;
  border: 1px solid #ebeef5;
  border-radius: 6px;
  background: #fff;
  max-height: 690px;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.mp-wrap.fullscreen .mp-detail {
  max-height: none;
}

.mp-detail-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 6px 10px 6px 14px;
  border-bottom: 1px solid #f0f2f5;
  background: #fafbfc;
  flex-shrink: 0;
}

.mp-detail-bar-title {
  font-size: 12px;
  color: #909399;
}

.mp-close-btn {
  border: none;
  background: transparent;
  color: #909399;
  cursor: pointer;
  padding: 2px 4px;
  display: inline-flex;
  align-items: center;
}

.mp-close-btn:hover {
  color: #f56c6c;
}

.mp-detail-body {
  padding: 14px 16px;
  overflow: auto;
  flex: 1 1 auto;
}

.mpd-title {
  font-size: 15px;
  font-weight: 600;
  color: #303133;
  line-height: 1.5;
  word-break: break-word;
}

.mpd-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 8px;
}

.mpd-section {
  margin-top: 14px;
}

.mpd-label {
  font-size: 12px;
  color: #909399;
  margin-bottom: 6px;
}

.mpd-summary {
  font-size: 13px;
  color: #303133;
  line-height: 1.7;
}

.mpd-quote {
  font-size: 12px;
  color: #606266;
  line-height: 1.7;
  background: #f5f7fa;
  border-radius: 4px;
  padding: 8px 10px;
  white-space: pre-wrap;
  word-break: break-word;
}

.mpd-dep-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  margin-bottom: 6px;
}

.mpd-dep-label {
  font-size: 12px;
  color: #909399;
}

.mpd-dep-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 8px;
  border-radius: 4px;
  font-size: 12px;
  cursor: pointer;
  border: 1px solid #dcdfe6;
  background: #f5f7fa;
  color: #303133;
}

.mpd-dep-chip em {
  font-style: normal;
  font-size: 11px;
  color: #909399;
}

.mpd-dep-chip.up {
  border-color: #c6e2ff;
  background: #ecf5ff;
  color: #409eff;
}

.mpd-dep-chip.up:hover {
  background: #d9ecff;
}

.mpd-dep-chip.down {
  border-color: #f5dab1;
  background: #fdf6ec;
  color: #b88230;
}

.mpd-dep-chip.down:hover {
  background: #faecd8;
}

.mpd-empty {
  font-size: 12px;
  color: #909399;
}

.mpd-point {
  padding: 6px 8px;
  border: 1px solid #ebeef5;
  border-radius: 4px;
  margin-bottom: 6px;
  cursor: pointer;
  background: #fff;
}

.mpd-point:hover {
  border-color: #c6e2ff;
  background: #f5f9ff;
}

.mpd-point.active {
  border-color: #409eff;
  background: #ecf5ff;
}

.mpd-point-head {
  display: flex;
  gap: 6px;
  line-height: 1.5;
}

.mpd-point-id {
  font-size: 12px;
  font-weight: 600;
  color: #409eff;
  white-space: nowrap;
}

.mpd-point-summary {
  font-size: 12px;
  color: #303133;
  word-break: break-word;
}

.mpd-point-quote {
  margin-top: 3px;
  font-size: 11px;
  color: #909399;
  line-height: 1.6;
  overflow: hidden;
  text-overflow: ellipsis;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
}
</style>
