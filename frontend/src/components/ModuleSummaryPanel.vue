<script setup lang="ts">
import { computed, ref } from 'vue'
import { ArrowDown, ArrowRight, Search } from '@element-plus/icons-vue'
import type { ModuleLegend, ModuleTopology, RequirementPoint, TestCaseItem } from '@/api/testcase'
import ModulePointMindmap from '@/components/ModulePointMindmap.vue'

const props = defineProps<{
  modules: ModuleLegend[]
  points: RequirementPoint[]
  cases: TestCaseItem[]
  topology?: ModuleTopology | null
}>()

const emit = defineEmits<{ (e: 'focus-module', module: string): void }>()

const DEFAULT_DOMAIN = '未分领域'

const keyword = ref('')
const expanded = ref<Record<string, boolean>>({})
const domainCollapsed = ref<Record<string, boolean>>({})
const viewMode = ref<'mindmap' | 'list'>('mindmap')

interface DepChip {
  module: string
  type: string
  reason: string
}

interface ModuleGroup {
  module: string
  abbr: string
  domain: string
  summary: string
  points: RequirementPoint[]
  visiblePoints: RequirementPoint[]
  caseCount: number
  upstream: DepChip[]
  downstream: DepChip[]
}

const pointModuleMap = computed(() => {
  const map: Record<string, string> = {}
  props.points.forEach((p) => {
    map[p.id] = p.module
  })
  return map
})

const caseCountByModule = computed(() => {
  const counts: Record<string, number> = {}
  props.cases.forEach((c) => {
    const module = pointModuleMap.value[c.pointId] ?? c.module ?? ''
    if (module) counts[module] = (counts[module] ?? 0) + 1
  })
  return counts
})

const nodeSummary = computed(() => {
  const map: Record<string, string> = {}
  ;(props.topology?.nodes ?? []).forEach((n) => {
    map[n.module] = n.summary
  })
  return map
})

const pointsByModule = computed(() => {
  const map: Record<string, RequirementPoint[]> = {}
  props.points.forEach((p) => {
    if (!map[p.module]) map[p.module] = []
    map[p.module].push(p)
  })
  return map
})

const upstreamByModule = computed(() => {
  const map: Record<string, DepChip[]> = {}
  ;(props.topology?.edges ?? []).forEach((e) => {
    if (!map[e.to]) map[e.to] = []
    map[e.to].push({ module: e.from, type: e.type, reason: e.reason })
  })
  return map
})

const downstreamByModule = computed(() => {
  const map: Record<string, DepChip[]> = {}
  ;(props.topology?.edges ?? []).forEach((e) => {
    if (!map[e.from]) map[e.from] = []
    map[e.from].push({ module: e.to, type: e.type, reason: e.reason })
  })
  return map
})

const edgeCount = computed(() => props.topology?.edges?.length ?? 0)

function includesKeyword(text: string | undefined, kw: string) {
  return !!text && text.toLowerCase().includes(kw)
}

function pointMatched(p: RequirementPoint, kw: string) {
  return includesKeyword(p.id, kw) || includesKeyword(p.summary, kw) || includesKeyword(p.sourceQuote, kw)
}

function domainOf(legend: ModuleLegend) {
  return (legend.domain || '').trim() || DEFAULT_DOMAIN
}

const allGroups = computed<ModuleGroup[]>(() => {
  const list: ModuleLegend[] = [...props.modules]
  const known = new Set(list.map((m) => m.module))
  // 兜底：拓扑节点里有、模块对照表里没有的模块也展示出来
  ;(props.topology?.nodes ?? []).forEach((n) => {
    if (!known.has(n.module)) {
      known.add(n.module)
      list.push({ module: n.module, abbr: n.abbr })
    }
  })
  return list.map((m) => {
    const pts = pointsByModule.value[m.module] ?? []
    const summary = nodeSummary.value[m.module] || (pts.length ? '共 ' + pts.length + ' 个需求点' : '暂无需求点')
    return {
      module: m.module,
      abbr: m.abbr,
      domain: domainOf(m),
      summary,
      points: pts,
      visiblePoints: pts,
      caseCount: caseCountByModule.value[m.module] ?? 0,
      upstream: upstreamByModule.value[m.module] ?? [],
      downstream: downstreamByModule.value[m.module] ?? []
    }
  })
})

const groups = computed<ModuleGroup[]>(() => {
  const kw = keyword.value.trim().toLowerCase()
  if (!kw) return allGroups.value
  const result: ModuleGroup[] = []
  allGroups.value.forEach((g) => {
    const selfMatched = includesKeyword(g.module, kw) || includesKeyword(g.abbr, kw) || includesKeyword(g.summary, kw)
    const domainMatched = includesKeyword(g.domain, kw)
    const matchedPoints = g.points.filter((p) => pointMatched(p, kw))
    if (selfMatched || domainMatched) {
      result.push(g)
    } else if (matchedPoints.length) {
      result.push({ ...g, visiblePoints: matchedPoints })
    }
  })
  return result
})

interface DomainSection {
  domain: string
  modules: ModuleGroup[]
  pointCount: number
}

const domainSections = computed<DomainSection[]>(() => {
  const sections: DomainSection[] = []
  const byName = new Map<string, DomainSection>()
  groups.value.forEach((g) => {
    let sec = byName.get(g.domain)
    if (!sec) {
      sec = { domain: g.domain, modules: [], pointCount: 0 }
      byName.set(g.domain, sec)
      sections.push(sec)
    }
    sec.modules.push(g)
    sec.pointCount += g.visiblePoints.length
  })
  return sections
})

const domainCount = computed(() => {
  const set = new Set(allGroups.value.map((g) => g.domain))
  return set.size
})

const legacyNoDomain = computed(() => props.modules.length > 0 && props.modules.every((m) => !(m.domain || '').trim()))

function isOpen(g: ModuleGroup) {
  return !!keyword.value.trim() || !!expanded.value[g.module]
}

function toggle(module: string) {
  expanded.value = { ...expanded.value, [module]: !expanded.value[module] }
}

function isDomainOpen(domain: string) {
  return !domainCollapsed.value[domain]
}

function toggleDomain(domain: string) {
  domainCollapsed.value = { ...domainCollapsed.value, [domain]: !domainCollapsed.value[domain] }
}

function expandAll() {
  const next: Record<string, boolean> = {}
  allGroups.value.forEach((g) => {
    next[g.module] = true
  })
  expanded.value = next
  domainCollapsed.value = {}
}

function collapseAll() {
  expanded.value = {}
}

function focusDep(module: string) {
  emit('focus-module', module)
}
</script>

<template>
  <div class="summary-panel">
    <div class="toolbar">
      <div class="toolbar-left">
        <el-radio-group v-model="viewMode" size="small">
          <el-radio-button value="mindmap">脑图</el-radio-button>
          <el-radio-button value="list">列表</el-radio-button>
        </el-radio-group>
        <el-input
          v-model="keyword"
          :prefix-icon="Search"
          clearable
          placeholder="搜索业务领域 / 模块 / 缩写 / 职责摘要 / 需求点"
          class="search-input"
        />
        <template v-if="viewMode === 'list'">
          <el-button size="small" @click="expandAll">展开全部</el-button>
          <el-button size="small" @click="collapseAll">收起全部</el-button>
        </template>
      </div>
      <div class="toolbar-stats">
        共 {{ domainCount }} 个业务领域 · {{ allGroups.length }} 个模块 · {{ points.length }} 个需求点 ·
        {{ edgeCount }} 条依赖关系
        <span v-if="keyword.trim()">（命中 {{ groups.length }} 个模块）</span>
      </div>
    </div>

    <el-alert
      v-if="legacyNoDomain"
      type="info"
      :closable="false"
      show-icon
      class="tip"
      title="当前任务的需求点尚未划分业务领域（旧数据），全部归入「未分领域」；重新拆分需求点后会按「业务领域 → 小模块 → 需求点」三层生成"
    />

    <el-alert
      v-if="allGroups.length && !edgeCount"
      type="info"
      :closable="false"
      show-icon
      class="tip"
      title="还没有模块间依赖关系数据，可到「依赖拓扑」页点「分析依赖关系」生成（会调用模型分析各模块职责与依赖原因）"
    />

    <!-- 脑图视图：业务领域 → 小模块 → 需求点，点击模块看职责、依赖关联（弧线高亮）与需求点 -->
    <ModulePointMindmap
      v-if="viewMode === 'mindmap'"
      :modules="modules"
      :points="points"
      :cases="cases"
      :topology="topology"
      :keyword="keyword"
      @focus-module="focusDep"
    />

    <!-- 列表视图：按业务领域分组 -->
    <template v-else>
      <div v-if="!groups.length" class="empty-tip">
        没有匹配「{{ keyword }}」的业务领域、模块或需求点
      </div>

      <div v-else class="module-list">
        <div v-for="sec in domainSections" :key="sec.domain" class="domain-section">
          <div class="domain-head" @click="toggleDomain(sec.domain)">
            <el-icon class="caret">
              <ArrowDown v-if="isDomainOpen(sec.domain)" />
              <ArrowRight v-else />
            </el-icon>
            <span class="domain-name">{{ sec.domain }}</span>
            <el-tag size="small" type="warning" effect="plain">{{ sec.modules.length }} 个模块</el-tag>
            <el-tag size="small" effect="plain">{{ sec.pointCount }} 个需求点</el-tag>
          </div>

          <div v-if="isDomainOpen(sec.domain)" class="domain-body">
            <div v-for="g in sec.modules" :key="g.module" class="module-card">
              <div class="module-head" @click="toggle(g.module)">
                <el-icon class="caret">
                  <ArrowDown v-if="isOpen(g)" />
                  <ArrowRight v-else />
                </el-icon>
                <span class="module-name">{{ g.module }}</span>
                <el-tag size="small" type="info" effect="plain">{{ g.abbr }}</el-tag>
                <el-tag size="small" effect="plain">{{ g.points.length }} 个需求点</el-tag>
                <el-tag size="small" type="success" effect="plain">{{ g.caseCount }} 条用例</el-tag>
                <span class="module-summary">{{ g.summary }}</span>
              </div>

              <div v-if="g.upstream.length || g.downstream.length" class="dep-row">
                <template v-if="g.upstream.length">
                  <span class="dep-label">前置依赖（先测）：</span>
                  <el-tooltip
                    v-for="d in g.upstream"
                    :key="'up-' + g.module + '-' + d.module"
                    :content="d.type + '：' + d.reason"
                    placement="top"
                  >
                    <span class="dep-chip up" @click.stop="focusDep(d.module)">
                      {{ d.module }}<em>{{ d.type }}</em>
                    </span>
                  </el-tooltip>
                </template>
                <template v-if="g.downstream.length">
                  <span class="dep-label">被依赖（后续）：</span>
                  <el-tooltip
                    v-for="d in g.downstream"
                    :key="'down-' + g.module + '-' + d.module"
                    :content="d.type + '：' + d.reason"
                    placement="top"
                  >
                    <span class="dep-chip down" @click.stop="focusDep(d.module)">
                      {{ d.module }}<em>{{ d.type }}</em>
                    </span>
                  </el-tooltip>
                </template>
              </div>

              <div v-if="isOpen(g)" class="module-body">
                <el-table
                  v-if="g.visiblePoints.length"
                  :data="g.visiblePoints"
                  border
                  stripe
                  size="small"
                >
                  <el-table-column prop="id" label="需求点" width="90" />
                  <el-table-column prop="summary" label="说明" min-width="260" />
                  <el-table-column prop="sourceQuote" label="来源原文" min-width="300" show-overflow-tooltip />
                </el-table>
                <div v-else class="no-points">该模块暂无需求点</div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </template>
  </div>
</template>

<style scoped>
.summary-panel {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}

.toolbar-left {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.search-input {
  width: 340px;
}

.toolbar-stats {
  font-size: 12px;
  color: #909399;
}

.tip {
  margin-bottom: 2px;
}

.empty-tip {
  padding: 24px;
  text-align: center;
  color: #909399;
  font-size: 13px;
  background: #fafafa;
  border-radius: 4px;
}

.module-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
  max-height: 72vh;
  overflow: auto;
  padding-right: 4px;
}

.domain-section {
  border: 1px solid #f0e2cc;
  border-radius: 6px;
  background: #fffdf9;
}

.domain-head {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
  cursor: pointer;
  user-select: none;
  background: #fdf6ec;
  border-bottom: 1px solid #f5e6cf;
  border-radius: 6px 6px 0 0;
}

.domain-head:hover {
  background: #faecd8;
}

.domain-name {
  font-size: 14px;
  font-weight: 600;
  color: #b88230;
}

.domain-body {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 10px;
}

.module-card {
  border: 1px solid #ebeef5;
  border-radius: 6px;
  background: #fff;
}

.module-head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  padding: 8px 10px;
  cursor: pointer;
  user-select: none;
}

.module-head:hover {
  background: #f5f7fa;
}

.caret {
  color: #909399;
  font-size: 12px;
}

.module-name {
  font-size: 13px;
  font-weight: 600;
  color: #303133;
}

.module-summary {
  flex: 1 1 260px;
  min-width: 0;
  font-size: 12px;
  color: #606266;
  line-height: 1.5;
}

.dep-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  padding: 0 10px 8px 28px;
}

.dep-label {
  font-size: 12px;
  color: #909399;
}

.dep-chip {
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

.dep-chip em {
  font-style: normal;
  font-size: 11px;
  color: #909399;
}

.dep-chip.up {
  border-color: #c6e2ff;
  background: #ecf5ff;
  color: #409eff;
}

.dep-chip.up:hover {
  background: #d9ecff;
}

.dep-chip.down {
  border-color: #f5dab1;
  background: #fdf6ec;
  color: #b88230;
}

.dep-chip.down:hover {
  background: #faecd8;
}

.module-body {
  padding: 0 10px 10px;
}

.no-points {
  padding: 12px;
  text-align: center;
  color: #909399;
  font-size: 12px;
}

@media (max-width: 900px) {
  .search-input {
    width: 220px;
  }
}
</style>
