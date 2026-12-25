<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ArrowDown, ArrowRight, Close, Search } from '@element-plus/icons-vue'
import type { ModuleLegend, RequirementPoint, TestCaseItem } from '@/api/testcase'
import CaseDetailPanel from './CaseDetailPanel.vue'
import CaseMindmapGraph from './CaseMindmapGraph.vue'

const props = defineProps<{
  cases: TestCaseItem[]
  points: RequirementPoint[]
  modules: ModuleLegend[]
}>()

const RENDER_STEP = 300

type ViewMode = 'grouped' | 'flat' | 'mindmap'

const viewMode = ref<ViewMode>('grouped')
const keyword = ref('')
const priority = ref<'' | 'P0' | 'P1' | 'P2'>('')
const selectedId = ref('')
const expanded = ref<Record<string, boolean>>({})
const renderLimit = ref(RENDER_STEP)
const defaultExpanded = ref(false)

const priorityType: Record<string, 'danger' | 'warning' | 'info'> = {
  P0: 'danger',
  P1: 'warning',
  P2: 'info'
}

interface PointGroup {
  key: string
  pointId: string
  summary: string
  cases: TestCaseItem[]
}

interface ModuleGroup {
  module: string
  abbr: string
  pointGroups: PointGroup[]
  cases: TestCaseItem[]
  p0: number
  p1: number
  p2: number
}

interface Row {
  kind: 'module' | 'point' | 'case' | 'more'
  key: string
  module?: string
  abbr?: string
  count?: number
  p0?: number
  p1?: number
  p2?: number
  collapsed?: boolean
  pointId?: string
  summary?: string
  item?: TestCaseItem
}

const pointMap = computed<Record<string, RequirementPoint>>(() => {
  const map: Record<string, RequirementPoint> = {}
  props.points.forEach((p) => {
    map[p.id] = p
  })
  return map
})

const moduleAbbr = computed<Record<string, string>>(() => {
  const map: Record<string, string> = {}
  props.modules.forEach((m) => {
    map[m.module] = m.abbr
  })
  return map
})

function moduleOfCase(c: TestCaseItem) {
  const p = pointMap.value[c.pointId]
  return (p && p.module) || c.module || '未归属模块'
}

const allGroups = computed<ModuleGroup[]>(() => {
  const moduleMap = new Map<string, ModuleGroup>()
  const ensure = (module: string): ModuleGroup => {
    let g = moduleMap.get(module)
    if (!g) {
      g = { module, abbr: moduleAbbr.value[module] ?? '', pointGroups: [], cases: [], p0: 0, p1: 0, p2: 0 }
      moduleMap.set(module, g)
    }
    return g
  }
  props.modules.forEach((m) => ensure(m.module))
  props.cases.forEach((c) => {
    const module = moduleOfCase(c)
    const g = ensure(module)
    g.cases.push(c)
    if (c.priority === 'P0') g.p0++
    else if (c.priority === 'P1') g.p1++
    else if (c.priority === 'P2') g.p2++
    const point = pointMap.value[c.pointId]
    let pg = g.pointGroups.find((x) => x.pointId === c.pointId)
    if (!pg) {
      pg = {
        key: 'p:' + module + ':' + (c.pointId || '—'),
        pointId: c.pointId || '—',
        summary: point?.summary ?? '',
        cases: []
      }
      g.pointGroups.push(pg)
    }
    pg.cases.push(c)
  })
  const pointOrder: Record<string, number> = {}
  props.points.forEach((p, i) => {
    pointOrder[p.id] = i
  })
  const out: ModuleGroup[] = []
  moduleMap.forEach((g) => {
    if (!g.cases.length) return
    g.pointGroups.sort((a, b) => {
      const ia = pointOrder[a.pointId] ?? 99999
      const ib = pointOrder[b.pointId] ?? 99999
      return ia - ib || a.pointId.localeCompare(b.pointId)
    })
    out.push(g)
  })
  return out
})

function countPrio(list: TestCaseItem[]) {
  const stat = { total: list.length, p0: 0, p1: 0, p2: 0 }
  list.forEach((c) => {
    if (c.priority === 'P0') stat.p0++
    else if (c.priority === 'P1') stat.p1++
    else if (c.priority === 'P2') stat.p2++
  })
  return stat
}

const totalStats = computed(() => countPrio(props.cases))
const kw = computed(() => keyword.value.trim().toLowerCase())
const filtering = computed(() => !!kw.value || !!priority.value)

function textOfCase(c: TestCaseItem) {
  return [c.id, c.title, c.precondition, (c.steps || []).join(' '), c.expected, c.pointId, c.module]
    .join(' ')
    .toLowerCase()
}

const filteredGroups = computed<ModuleGroup[]>(() => {
  const k = kw.value
  const p = priority.value
  if (!k && !p) return allGroups.value
  const out: ModuleGroup[] = []
  allGroups.value.forEach((g) => {
    const moduleHit = !!k && ((g.module || '').toLowerCase().includes(k) || (g.abbr || '').toLowerCase().includes(k))
    const pointGroups: PointGroup[] = []
    g.pointGroups.forEach((pg) => {
      const pointHit =
        moduleHit ||
        (!!k && ((pg.pointId || '').toLowerCase().includes(k) || (pg.summary || '').toLowerCase().includes(k)))
      const cases = pg.cases.filter((c) => {
        if (p && c.priority !== p) return false
        if (!k || pointHit) return true
        return textOfCase(c).includes(k)
      })
      if (cases.length) pointGroups.push({ ...pg, cases })
    })
    if (!pointGroups.length) return
    const flat = pointGroups.flatMap((pg) => pg.cases)
    const stat = countPrio(flat)
    out.push({ module: g.module, abbr: g.abbr, pointGroups, cases: flat, p0: stat.p0, p1: stat.p1, p2: stat.p2 })
  })
  return out
})

const filteredCases = computed(() => filteredGroups.value.flatMap((g) => g.cases))
const filteredStats = computed(() => countPrio(filteredCases.value))

watch(allGroups, (groups) => {
  if (defaultExpanded.value || !groups.length) return
  defaultExpanded.value = true
  const first = groups[0]
  const next: Record<string, boolean> = {}
  next['m:' + first.module] = true
  if (first.pointGroups.length) next[first.pointGroups[0].key] = true
  expanded.value = next
}, { immediate: true })

watch(
  () => [keyword.value, priority.value],
  () => {
    renderLimit.value = RENDER_STEP
  }
)

// 默认不选中任何用例：详情面板只在用户点击用例后出现；筛选后若选中的用例不在结果里则自动关闭
watch(filteredCases, (list) => {
  if (selectedId.value && !list.some((c) => c.id === selectedId.value)) {
    selectedId.value = ''
  }
})

function isKeyOpen(key: string, autoOpen: boolean) {
  const v = expanded.value[key]
  return v === undefined ? autoOpen : v
}

function toggleKey(key: string, autoOpen: boolean) {
  expanded.value = { ...expanded.value, [key]: !isKeyOpen(key, autoOpen) }
}

function expandAll() {
  const next: Record<string, boolean> = {}
  filteredGroups.value.forEach((g) => {
    next['m:' + g.module] = true
    g.pointGroups.forEach((pg) => {
      next[pg.key] = true
    })
  })
  expanded.value = next
}

function collapseAll() {
  const next: Record<string, boolean> = {}
  filteredGroups.value.forEach((g) => {
    next['m:' + g.module] = false
    g.pointGroups.forEach((pg) => {
      next[pg.key] = false
    })
  })
  expanded.value = next
}

const rows = computed<Row[]>(() => {
  const result: Row[] = []
  const auto = filtering.value
  let rendered = 0
  let truncated = false
  outer: for (const g of filteredGroups.value) {
    const modKey = 'm:' + g.module
    const modOpen = isKeyOpen(modKey, auto)
    result.push({
      kind: 'module',
      key: modKey,
      module: g.module,
      abbr: g.abbr,
      count: g.cases.length,
      p0: g.p0,
      p1: g.p1,
      p2: g.p2,
      collapsed: !modOpen
    })
    if (!modOpen) continue
    for (const pg of g.pointGroups) {
      const pgOpen = isKeyOpen(pg.key, auto)
      result.push({
        kind: 'point',
        key: pg.key,
        module: g.module,
        pointId: pg.pointId,
        summary: pg.summary,
        count: pg.cases.length,
        collapsed: !pgOpen
      })
      if (!pgOpen) continue
      for (const c of pg.cases) {
        if (rendered >= renderLimit.value) {
          truncated = true
          break outer
        }
        result.push({ kind: 'case', key: 'c:' + c.id, item: c })
        rendered++
      }
    }
  }
  if (truncated) result.push({ kind: 'more', key: 'more' })
  return result
})

const flatCases = computed(() => filteredCases.value.slice(0, renderLimit.value))
const flatMore = computed(() => filteredCases.value.length > renderLimit.value)

function loadMore() {
  renderLimit.value += RENDER_STEP
}

const selectedCase = computed<TestCaseItem | null>(() => props.cases.find((c) => c.id === selectedId.value) ?? null)
const selectedIndex = computed(() => filteredCases.value.findIndex((c) => c.id === selectedId.value))
const selectedPoint = computed<RequirementPoint | null>(() => {
  if (!selectedCase.value) return null
  return pointMap.value[selectedCase.value.pointId] ?? null
})
const selectedModule = computed(() => (selectedCase.value ? moduleOfCase(selectedCase.value) : ''))

function selectCase(c: TestCaseItem) {
  selectedId.value = c.id
}

function closeDetail() {
  selectedId.value = ''
}

function selectCaseById(id: string) {
  const c = props.cases.find((x) => x.id === id)
  if (c) selectCase(c)
}

function stepSelected(delta: number) {
  const list = filteredCases.value
  const i = list.findIndex((c) => c.id === selectedId.value)
  const target = list[i + delta]
  if (target) selectedId.value = target.id
}

function resetFilters() {
  keyword.value = ''
  priority.value = ''
}

function togglePriority(p: 'P0' | 'P1' | 'P2') {
  priority.value = priority.value === p ? '' : p
}

</script>

<template>
  <div v-if="!cases.length" class="wb-empty">
    <el-empty description="还没有测试用例，请点上方「生成用例」" />
  </div>

  <div v-else class="workbench">
    <div class="wb-toolbar">
      <div class="view-switch">
        <el-tooltip content="分组视图：按模块 / 需求点分组列表 + 右侧用例详情" placement="bottom">
          <button
            type="button"
            class="view-btn"
            aria-label="分组视图"
            :class="{ active: viewMode === 'grouped' }"
            @click="viewMode = 'grouped'"
          >
            <svg width="16" height="16" viewBox="0 0 16 16" fill="none">
              <rect x="1.5" y="2.5" width="5.5" height="5" rx="1" stroke="currentColor" stroke-width="1.3" />
              <rect x="9" y="2.5" width="5.5" height="11" rx="1" stroke="currentColor" stroke-width="1.3" />
              <rect x="1.5" y="9" width="5.5" height="4.5" rx="1" stroke="currentColor" stroke-width="1.3" />
            </svg>
          </button>
        </el-tooltip>
        <el-tooltip content="平铺视图：不分组的扁平用例列表 + 右侧用例详情" placement="bottom">
          <button
            type="button"
            class="view-btn"
            aria-label="平铺视图"
            :class="{ active: viewMode === 'flat' }"
            @click="viewMode = 'flat'"
          >
            <svg width="16" height="16" viewBox="0 0 16 16" fill="none">
              <path d="M5 4h9M5 8h9M5 12h9" stroke="currentColor" stroke-width="1.3" stroke-linecap="round" />
              <circle cx="2.4" cy="4" r="1" fill="currentColor" />
              <circle cx="2.4" cy="8" r="1" fill="currentColor" />
              <circle cx="2.4" cy="12" r="1" fill="currentColor" />
            </svg>
          </button>
        </el-tooltip>
        <el-tooltip content="脑图视图：全部用例 → 模块 → 需求点 → 用例 的层级脑图" placement="bottom">
          <button
            type="button"
            class="view-btn"
            aria-label="脑图视图"
            :class="{ active: viewMode === 'mindmap' }"
            @click="viewMode = 'mindmap'"
          >
            <svg width="16" height="16" viewBox="0 0 16 16" fill="none">
              <circle cx="3.5" cy="8" r="2" stroke="currentColor" stroke-width="1.3" />
              <circle cx="12.5" cy="4" r="2" stroke="currentColor" stroke-width="1.3" />
              <circle cx="12.5" cy="12" r="2" stroke="currentColor" stroke-width="1.3" />
              <path d="M5.3 7.2 10.7 4.8M5.3 8.8l5.4 2.4" stroke="currentColor" stroke-width="1.2" />
            </svg>
          </button>
        </el-tooltip>
      </div>

      <div class="wb-stats">
        <span class="stat-main">用例 {{ totalStats.total }} 条</span>
        <span class="stat-sep">|</span>
        <span>模块 {{ allGroups.length }}</span>
        <span class="stat-sep">·</span>
        <span>P0 {{ totalStats.p0 }}</span>
        <span class="stat-sep">·</span>
        <span>P1 {{ totalStats.p1 }}</span>
        <span class="stat-sep">·</span>
        <span>P2 {{ totalStats.p2 }}</span>
        <template v-if="filtering">
          <span class="stat-sep">|</span>
          <span class="stat-filtered">筛选后 {{ filteredStats.total }} 条（P0 {{ filteredStats.p0 }} · P1 {{ filteredStats.p1 }} · P2 {{ filteredStats.p2 }}）</span>
        </template>
      </div>

      <div v-if="viewMode === 'grouped'" class="wb-actions">
        <el-button size="small" @click="expandAll">展开全部</el-button>
        <el-button size="small" @click="collapseAll">收起到模块</el-button>
      </div>
    </div>

    <div class="wb-filters">
      <el-input
        v-model="keyword"
        :prefix-icon="Search"
        clearable
        placeholder="搜索用例编号 / 标题 / 步骤 / 预期 / 需求点 / 模块"
        class="wb-search"
      />
      <div class="prio-chips">
        <span class="prio-chip" :class="{ active: !priority }" @click="priority = ''">全部</span>
        <span class="prio-chip p0" :class="{ active: priority === 'P0' }" @click="togglePriority('P0')">P0 {{ totalStats.p0 }}</span>
        <span class="prio-chip p1" :class="{ active: priority === 'P1' }" @click="togglePriority('P1')">P1 {{ totalStats.p1 }}</span>
        <span class="prio-chip p2" :class="{ active: priority === 'P2' }" @click="togglePriority('P2')">P2 {{ totalStats.p2 }}</span>
      </div>
      <el-button v-if="filtering" size="small" text @click="resetFilters">清空筛选</el-button>
    </div>

    <div class="wb-main" :class="{ 'has-detail': !!selectedCase }">
      <div class="wb-left">
        <!-- 分组视图：模块 → 需求点 → 用例 折叠树 -->
        <div v-if="viewMode === 'grouped'" class="case-list">
          <template v-for="row in rows" :key="row.key">
            <div v-if="row.kind === 'module'" class="grp-module" @click="toggleKey(row.key, filtering)">
              <el-icon class="caret">
                <ArrowDown v-if="!row.collapsed" />
                <ArrowRight v-else />
              </el-icon>
              <span class="gm-name">{{ row.module }}</span>
              <el-tag v-if="row.abbr" size="small" type="info" effect="plain">{{ row.abbr }}</el-tag>
              <span class="gm-count">({{ row.count }})</span>
              <span class="gm-prio">P0 {{ row.p0 }} · P1 {{ row.p1 }} · P2 {{ row.p2 }}</span>
            </div>

            <div v-else-if="row.kind === 'point'" class="grp-point" @click="toggleKey(row.key, filtering)">
              <el-icon class="caret">
                <ArrowDown v-if="!row.collapsed" />
                <ArrowRight v-else />
              </el-icon>
              <span class="gp-id">{{ row.pointId }}</span>
              <span class="gp-summary">{{ row.summary }}</span>
              <span class="gp-count">({{ row.count }})</span>
            </div>

            <div
              v-else-if="row.kind === 'case' && row.item"
              class="case-row"
              :class="{ selected: row.item.id === selectedId }"
              @click="selectCase(row.item)"
            >
              <div class="cr-title-line">
                <el-tag size="small" :type="priorityType[row.item.priority] ?? 'info'">{{ row.item.priority }}</el-tag>
                <span class="cr-title">{{ row.item.title }}</span>
                <el-tag v-if="row.item.inferred" size="small" type="warning" effect="plain">推断</el-tag>
              </div>
              <div class="cr-meta">
                <span class="cr-tag">{{ (row.item.steps || []).length }} 步</span>
                <span class="cr-tag">{{ row.item.pointId }}</span>
                <span class="cr-id">{{ row.item.id }}</span>
              </div>
              <div class="cr-expected">预期：{{ row.item.expected }}</div>
            </div>

            <div v-else class="rows-more" @click="loadMore">
              已渲染前 {{ renderLimit }} 条用例，点击加载更多（剩余 {{ filteredCases.length - renderLimit }} 条，或用搜索 / 筛选缩小范围）
            </div>
          </template>

          <div v-if="!filteredGroups.length" class="list-empty">
            没有匹配的用例，试试换个关键词或
            <el-button size="small" text type="primary" @click="resetFilters">清空筛选</el-button>
          </div>
        </div>

        <!-- 平铺视图：不分组扁平列表 -->
        <div v-else-if="viewMode === 'flat'" class="case-list flat">
          <div
            v-for="c in flatCases"
            :key="c.id"
            class="case-row flat-row"
            :class="{ selected: c.id === selectedId }"
            @click="selectCase(c)"
          >
            <div class="cr-title-line">
              <el-tag size="small" :type="priorityType[c.priority] ?? 'info'">{{ c.priority }}</el-tag>
              <span class="cr-title">{{ c.title }}</span>
              <el-tag v-if="c.inferred" size="small" type="warning" effect="plain">推断</el-tag>
            </div>
            <div class="cr-meta">
              <span class="cr-path">{{ moduleOfCase(c) }} / {{ c.pointId }}</span>
              <span class="cr-tag">{{ (c.steps || []).length }} 步</span>
              <span class="cr-id">{{ c.id }}</span>
            </div>
            <div class="cr-expected">预期：{{ c.expected }}</div>
          </div>

          <div v-if="flatMore" class="rows-more load-more-btn" @click="loadMore">
            加载更多（已显示 {{ flatCases.length }} / {{ filteredCases.length }} 条）
          </div>
          <div v-if="!filteredCases.length" class="list-empty">
            没有匹配的用例，试试换个关键词或
            <el-button size="small" text type="primary" @click="resetFilters">清空筛选</el-button>
          </div>
        </div>

        <!-- 脑图视图：全部用例 → 模块 → 需求点 → 用例 -->
        <CaseMindmapGraph
          v-else
          :groups="filteredGroups"
          :selected-case-id="selectedId"
          :filtering="filtering"
          :total-cases="filteredCases.length"
          @select-case="selectCaseById"
        />
      </div>

      <!-- 用例详情：点击用例后才出现，可关闭 -->
      <div v-if="selectedCase" class="wb-detail">
        <div class="detail-bar">
          <span class="detail-bar-title">用例详情</span>
          <button type="button" class="detail-close-btn" title="关闭详情" @click="closeDetail">
            <el-icon><Close /></el-icon>
          </button>
        </div>
        <div class="detail-body">
          <CaseDetailPanel
            :item="selectedCase"
            :point="selectedPoint"
            :module="selectedModule"
            :index="selectedIndex >= 0 ? selectedIndex : undefined"
            :total="filteredCases.length"
            @prev="stepSelected(-1)"
            @next="stepSelected(1)"
          />
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.wb-empty {
  padding: 8px 0;
}

.workbench {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.wb-toolbar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}

.view-switch {
  display: inline-flex;
  align-items: center;
  border: 1px solid #dcdfe6;
  border-radius: 6px;
  overflow: hidden;
  background: #fff;
}

.view-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 28px;
  border: none;
  background: #fff;
  color: #606266;
  cursor: pointer;
  padding: 0;
}

.view-btn + .view-btn {
  border-left: 1px solid #dcdfe6;
}

.view-btn:hover {
  color: #409eff;
  background: #f5f7fa;
}

.view-btn.active {
  color: #409eff;
  background: #ecf5ff;
}

.wb-stats {
  flex: 1 1 320px;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  font-size: 12px;
  color: #606266;
}

.stat-main {
  font-weight: 600;
  color: #303133;
}

.stat-sep {
  color: #dcdfe6;
}

.stat-filtered {
  color: #409eff;
}

.wb-actions {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-left: auto;
}

.wb-filters {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.wb-search {
  width: 340px;
}

.prio-chips {
  display: flex;
  align-items: center;
  gap: 6px;
}

.prio-chip {
  display: inline-flex;
  align-items: center;
  padding: 2px 10px;
  border: 1px solid #dcdfe6;
  border-radius: 4px;
  font-size: 12px;
  color: #606266;
  background: #fff;
  cursor: pointer;
  line-height: 1.6;
}

.prio-chip:hover {
  border-color: #c6e2ff;
  color: #409eff;
}

.prio-chip.active {
  border-color: #409eff;
  color: #409eff;
  background: #ecf5ff;
}

.prio-chip.p0.active {
  border-color: #f56c6c;
  color: #f56c6c;
  background: #fef0f0;
}

.prio-chip.p1.active {
  border-color: #e6a23c;
  color: #b88230;
  background: #fdf6ec;
}

.prio-chip.p2.active {
  border-color: #909399;
  color: #606266;
  background: #f4f4f5;
}

.wb-main {
  display: flex;
  align-items: flex-start;
  gap: 12px;
}

.wb-left {
  flex: 1 1 auto;
  min-width: 0;
}

.wb-detail {
  flex: 0 0 420px;
  width: 420px;
  border: 1px solid #ebeef5;
  border-radius: 6px;
  background: #fff;
  max-height: 76vh;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.detail-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 6px 10px 6px 14px;
  border-bottom: 1px solid #f0f2f5;
  background: #fafbfc;
  flex-shrink: 0;
}

.detail-bar-title {
  font-size: 12px;
  color: #909399;
}

.detail-close-btn {
  border: none;
  background: transparent;
  color: #909399;
  cursor: pointer;
  padding: 2px 4px;
  display: inline-flex;
  align-items: center;
}

.detail-close-btn:hover {
  color: #f56c6c;
}

.detail-body {
  padding: 14px 16px;
  overflow: auto;
  flex: 1 1 auto;
}

.case-list {
  border: 1px solid #ebeef5;
  border-radius: 6px;
  background: #fff;
  max-height: 76vh;
  overflow: auto;
}

.case-list.flat {
  border-radius: 6px;
}

.grp-module {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  padding: 7px 10px;
  background: #f5f7fa;
  border-bottom: 1px solid #ebeef5;
  cursor: pointer;
  user-select: none;
  position: sticky;
  top: 0;
  z-index: 2;
}

.grp-module:hover {
  background: #ecf2f9;
}

.caret {
  color: #909399;
  font-size: 12px;
}

.gm-name {
  font-size: 13px;
  font-weight: 600;
  color: #303133;
}

.gm-count {
  font-size: 12px;
  color: #606266;
}

.gm-prio {
  font-size: 11px;
  color: #a8abb2;
  margin-left: auto;
}

.grp-point {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 5px 10px 5px 26px;
  background: #fbfdff;
  border-bottom: 1px solid #f2f6fc;
  cursor: pointer;
  user-select: none;
}

.grp-point:hover {
  background: #f0f7ff;
}

.gp-id {
  font-size: 12px;
  font-weight: 600;
  color: #409eff;
  white-space: nowrap;
}

.gp-summary {
  flex: 1 1 auto;
  min-width: 0;
  font-size: 12px;
  color: #606266;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.gp-count {
  font-size: 11px;
  color: #a8abb2;
  white-space: nowrap;
}

.case-row {
  padding: 8px 12px 8px 44px;
  border-bottom: 1px solid #f2f6fc;
  cursor: pointer;
  background: #fff;
}

.case-row.flat-row {
  padding-left: 14px;
}

.case-row:hover {
  background: #f5f9ff;
}

.case-row.selected {
  background: #ecf5ff;
  box-shadow: inset 3px 0 0 #409eff;
}

.cr-title-line {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.cr-id {
  font-size: 11px;
  color: #a8abb2;
  white-space: nowrap;
}

.cr-title {
  font-size: 13px;
  font-weight: 600;
  color: #303133;
  line-height: 1.5;
  word-break: break-word;
}

.cr-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 5px;
  margin-top: 4px;
}

.cr-path {
  font-size: 11px;
  color: #a8abb2;
}

.cr-tag {
  font-size: 11px;
  color: #606266;
  background: #f4f4f5;
  border-radius: 3px;
  padding: 0 6px;
  line-height: 1.7;
}

.cr-expected {
  margin-top: 4px;
  font-size: 12px;
  color: #909399;
  line-height: 1.5;
  overflow: hidden;
  text-overflow: ellipsis;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
}

.rows-more {
  padding: 10px 12px;
  text-align: center;
  font-size: 12px;
  color: #e6a23c;
  background: #fdf6ec;
  border-bottom: 1px solid #ebeef5;
  cursor: pointer;
}

.rows-more:hover {
  background: #faecd8;
}

.list-empty {
  padding: 24px;
  text-align: center;
  font-size: 13px;
  color: #909399;
}
</style>
