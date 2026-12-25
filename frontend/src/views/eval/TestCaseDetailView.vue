<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ArrowLeft, Download, Refresh } from '@element-plus/icons-vue'
import {
  analyzeCaseTopology,
  authorCaseTask,
  confirmCaseTask,
  discardStagedCases,
  exportCaseTask,
  getCaseTask,
  planCaseTask,
  type ModuleTopology,
  type TestCaseItem,
  type TestCaseTaskDetail
} from '@/api/testcase'
import { useAuthStore } from '@/stores/auth'
import OperationLogTable from '@/components/OperationLogTable.vue'
import ModuleSummaryPanel from '@/components/ModuleSummaryPanel.vue'
import ModuleTopologyGraph from '@/components/ModuleTopologyGraph.vue'
import CaseWorkbenchPanel from '@/components/CaseWorkbenchPanel.vue'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const taskId = computed(() => Number(route.params.id))
const loading = ref(false)
const acting = ref<'' | 'plan' | 'author' | 'topology' | 'confirm' | 'discard'>('')
const detail = ref<TestCaseTaskDetail | null>(null)
const activeTab = ref('logs')
const tabInited = ref(false)

const statusMap: Record<string, { text: string; type: 'info' | 'warning' | 'success' | 'danger' | 'primary' }> = {
  CREATED: { text: '待拆分', type: 'info' },
  POINTS_READY: { text: '需求点就绪', type: 'warning' },
  CASES_STAGED: { text: '用例待确认（暂存）', type: 'warning' },
  CASES_READY: { text: '用例已入库', type: 'success' },
  FAILED: { text: '执行失败', type: 'danger' }
}

const actionLabels: Record<string, string> = {
  plan: '拆分需求点（调用模型）',
  author: '按模块生成测试用例（并行调用模型）',
  topology: '分析模块职责与依赖关系（并行调用模型）',
  confirm: '确认用例入库',
  discard: '丢弃暂存用例'
}

// 暂存待确认的用例：生成后先放暂存区，页面优先展示它用于预览；确认入库后才成为持久态 cases
const stagedCases = computed<TestCaseItem[]>(() => detail.value?.stagedCases ?? [])
const persistedCases = computed<TestCaseItem[]>(() => detail.value?.cases ?? [])
const hasStaged = computed(() => stagedCases.value.length > 0)
const previewCases = computed<TestCaseItem[]>(() =>
  stagedCases.value.length ? stagedCases.value : persistedCases.value
)
const casesTabLabel = computed(
  () => '测试用例（' + previewCases.value.length + (hasStaged.value ? ' 暂存' : '') + '）'
)

const focusModule = ref('')

const topologyData = computed<ModuleTopology>(() => detail.value?.topology ?? { nodes: [], edges: [] })
const topologyEdges = computed(() => topologyData.value.edges ?? [])

async function load(showLoading = true) {
  if (showLoading) loading.value = true
  try {
    detail.value = await getCaseTask(taskId.value)
    if (!tabInited.value && detail.value) {
      tabInited.value = true
      // 已经有需求点时优先进按模块汇总，避免默认落在记录页看不到拆分结果
      if (detail.value.points.length) activeTab.value = 'summary'
    }
  } catch {
    detail.value = null
  } finally {
    loading.value = false
  }
}

function back() {
  router.push('/eval/testcase')
}

async function runPlan() {
  acting.value = 'plan'
  try {
    const updated = await planCaseTask(taskId.value)
    ElMessage.success(updated.message || '需求点拆分完成')
    tabInited.value = true
    activeTab.value = 'summary'
    await load(false)
  } finally {
    acting.value = ''
  }
}

async function runTopology() {
  acting.value = 'topology'
  try {
    const topology = await analyzeCaseTopology(taskId.value)
    ElMessage.success(
      '已分析 ' + topology.nodes.length + ' 个模块的职责与 ' + topology.edges.length + ' 条依赖关系'
    )
    await load(false)
  } finally {
    acting.value = ''
  }
}

function onFocusModule(module: string) {
  activeTab.value = 'topology'
  focusModule.value = module
}

async function runAuthor() {
  acting.value = 'author'
  try {
    const updated = await authorCaseTask(taskId.value)
    ElMessage.success(updated.message || '测试用例已生成（暂存待确认）')
    tabInited.value = true
    activeTab.value = 'cases'
    await load(false)
  } finally {
    acting.value = ''
  }
}

async function runConfirm() {
  try {
    await ElMessageBox.confirm(
      '确认把暂存的 ' + stagedCases.value.length + ' 条测试用例入库为持久态用例？' +
        (persistedCases.value.length
          ? '当前已入库的 ' + persistedCases.value.length + ' 条用例会被本次结果替换。'
          : ''),
      '确认入库',
      { type: 'info', confirmButtonText: '确认入库', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  acting.value = 'confirm'
  try {
    const updated = await confirmCaseTask(taskId.value)
    ElMessage.success(updated.message || '已确认入库')
    await load(false)
  } finally {
    acting.value = ''
  }
}

async function runDiscard() {
  try {
    await ElMessageBox.confirm(
      '丢弃暂存后本次生成的 ' + stagedCases.value.length + ' 条用例不会入库' +
        (persistedCases.value.length ? '（已入库的 ' + persistedCases.value.length + ' 条用例保留不变）' : '') +
        '，确定丢弃？',
      '丢弃暂存用例',
      { type: 'warning', confirmButtonText: '丢弃', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  acting.value = 'discard'
  try {
    const updated = await discardStagedCases(taskId.value)
    ElMessage.success(updated.message || '已丢弃暂存用例')
    await load(false)
  } finally {
    acting.value = ''
  }
}

async function downloadCases() {
  try {
    const file = await exportCaseTask(taskId.value)
    const blob = new Blob([file.content], { type: 'text/markdown;charset=utf-8' })
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = file.fileName
    document.body.appendChild(link)
    link.click()
    document.body.removeChild(link)
    URL.revokeObjectURL(url)
    ElMessage.success('已导出 ' + file.fileName)
  } catch {
    // 错误提示由请求拦截器统一处理
  }
}

onMounted(() => load())
</script>

<template>
  <div class="detail-page">
    <el-card shadow="never">
      <div class="header">
        <div class="header-left">
          <el-button :icon="ArrowLeft" @click="back">返回列表</el-button>
          <span class="page-title">{{ detail ? detail.task.title : '测试用例任务详情' }}</span>
          <template v-if="detail">
            <el-tag :type="statusMap[detail.task.status]?.type ?? 'info'" size="small">
              {{ statusMap[detail.task.status]?.text ?? detail.task.status }}
            </el-tag>
            <el-tag size="small" :type="detail.task.provider === 'LLM' ? 'success' : 'warning'">
              {{ detail.task.provider === 'LLM' ? '真实模型' : '演示数据' }}
            </el-tag>
            <span class="summary-item">模块 {{ detail.task.moduleCount }}</span>
            <span class="summary-item">需求点 {{ detail.task.pointCount }}</span>
            <span class="summary-item">已入库用例 {{ detail.task.caseCount }}</span>
            <span v-if="detail.task.stagedCaseCount" class="summary-item staged-count">
              暂存待确认 {{ detail.task.stagedCaseCount }}
            </span>
          </template>
        </div>
        <div class="header-right">
          <el-button :icon="Refresh" @click="load()">刷新</el-button>
          <el-button
            v-if="auth.hasPerm('eval:testcase:run')"
            type="primary"
            :loading="acting === 'plan'"
            :disabled="!!acting"
            @click="runPlan"
          >
            拆分需求点
          </el-button>
          <el-button
            v-if="auth.hasPerm('eval:testcase:run')"
            type="primary"
            plain
            :loading="acting === 'author'"
            :disabled="!!acting || !detail?.task.pointCount"
            @click="runAuthor"
          >
            {{ hasStaged || detail?.task.caseCount ? '重新生成用例' : '生成用例' }}
          </el-button>
          <el-button
            v-if="hasStaged && auth.hasPerm('eval:testcase:run')"
            type="success"
            :loading="acting === 'confirm'"
            :disabled="!!acting"
            @click="runConfirm"
          >
            确认入库
          </el-button>
          <el-button
            v-if="hasStaged && auth.hasPerm('eval:testcase:run')"
            type="danger"
            plain
            :loading="acting === 'discard'"
            :disabled="!!acting"
            @click="runDiscard"
          >
            丢弃暂存
          </el-button>
          <el-button
            v-if="detail?.task.caseCount && !hasStaged"
            type="success"
            :icon="Download"
            @click="downloadCases"
          >
            导出 cases.md
          </el-button>
        </div>
      </div>

      <div v-if="detail" class="status-line">
        <span class="status-label">最近状态：</span>{{ detail.task.message }}
      </div>
      <div v-if="detail && hasStaged" class="staged-bar">
        <div class="staged-text">
          <strong>暂存待确认：</strong>本次生成 {{ stagedCases.length }} 条测试用例，尚未入库（下面「测试用例」页签展示的是暂存内容，可先预览）。
          确认入库后才会成为持久态用例并可导出 cases.md；重新生成只覆盖暂存，不影响已入库用例{{ detail.task.caseCount ? '（当前已入库 ' + detail.task.caseCount + ' 条）' : '' }}。
        </div>
        <div class="staged-actions">
          <el-button
            v-if="auth.hasPerm('eval:testcase:run')"
            type="success"
            size="small"
            :loading="acting === 'confirm'"
            :disabled="!!acting"
            @click="runConfirm"
          >
            确认入库
          </el-button>
          <el-button
            v-if="auth.hasPerm('eval:testcase:run')"
            type="danger"
            plain
            size="small"
            :loading="acting === 'discard'"
            :disabled="!!acting"
            @click="runDiscard"
          >
            丢弃暂存
          </el-button>
        </div>
      </div>
      <div v-if="detail" class="meta-line">
        <span>需求文件：{{ detail.task.requirementFileName }}（{{ detail.task.requirementLineCount }} 行）</span>
        <span>创建人：{{ detail.task.createdBy || '-' }}</span>
        <span>创建时间：{{ detail.task.createdAt }}</span>
        <span>更新时间：{{ detail.task.updatedAt }}</span>
      </div>

      <el-alert
        v-if="acting"
        type="info"
        :closable="false"
        show-icon
        class="busy-tip"
        :title="'正在执行「' + actionLabels[acting] + '」，耗时可能几分钟，请勿重复点击或关闭页面'"
      />
    </el-card>

    <el-card v-loading="loading" shadow="never">
      <template v-if="detail">
        <el-tabs v-model="activeTab">
          <el-tab-pane :label="'操作记录（' + detail.logs.length + '）'" name="logs">
            <OperationLogTable :logs="detail.logs" />
          </el-tab-pane>

          <el-tab-pane :label="casesTabLabel" name="cases">
            <CaseWorkbenchPanel :cases="previewCases" :points="detail.points" :modules="detail.modules" />
          </el-tab-pane>

          <el-tab-pane :label="'模块汇总（' + detail.modules.length + '）'" name="summary">
            <ModuleSummaryPanel
              v-if="detail.modules.length || detail.points.length"
              :modules="detail.modules"
              :points="detail.points"
              :cases="previewCases"
              :topology="detail.topology"
              @focus-module="onFocusModule"
            />
            <el-empty v-else description="还没有需求点，请点上方「拆分需求点」" />
          </el-tab-pane>

          <el-tab-pane :label="'依赖拓扑（' + topologyEdges.length + '）'" name="topology">
            <div class="topology-toolbar">
              <div class="topology-tip">
                箭头方向为「前置模块 → 依赖模块」：左侧是被依赖的基础模块，测试顺序建议先测左侧、再测右侧。点击节点查看职责摘要与每条依赖的原因。
              </div>
              <el-button
                v-if="auth.hasPerm('eval:testcase:run')"
                type="primary"
                plain
                size="small"
                :loading="acting === 'topology'"
                :disabled="!!acting || !detail.task.pointCount"
                @click="runTopology"
              >
                {{ topologyEdges.length ? '重新分析依赖关系' : '分析依赖关系' }}
              </el-button>
            </div>
            <ModuleTopologyGraph :topology="topologyData" :focus-module="focusModule" />
          </el-tab-pane>

          <el-tab-pane label="需求原文" name="requirement">
            <pre class="requirement-text">{{ detail.requirementText }}</pre>
          </el-tab-pane>
        </el-tabs>
      </template>
      <el-empty v-else-if="!loading" description="任务不存在或已被删除">
        <el-button @click="back">返回列表</el-button>
      </el-empty>
    </el-card>
  </div>
</template>

<style scoped>
.detail-page {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
}

.header-left {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}

.header-right {
  display: flex;
  align-items: center;
  gap: 8px;
}

.page-title {
  font-size: 16px;
  font-weight: 600;
}

.summary-item {
  font-size: 12px;
  color: #606266;
}

.staged-count {
  color: #b88230;
  font-weight: 600;
}

.staged-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 8px;
  padding: 8px 12px;
  border: 1px solid #f5dab1;
  border-radius: 4px;
  background: #fdf6ec;
}

.staged-text {
  font-size: 12px;
  color: #8a5a10;
  line-height: 1.7;
}

.staged-text strong {
  color: #b88230;
}

.staged-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.status-line {
  margin-top: 10px;
  font-size: 13px;
  color: #303133;
  line-height: 1.6;
  word-break: break-word;
}

.status-label {
  color: #909399;
}

.meta-line {
  margin-top: 6px;
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  font-size: 12px;
  color: #909399;
}

.busy-tip {
  margin-top: 10px;
}

.topology-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 10px;
}

.topology-tip {
  flex: 1 1 420px;
  font-size: 12px;
  color: #606266;
  line-height: 1.6;
}

.requirement-text {
  margin: 0;
  padding: 12px;
  background: #f5f7fa;
  border-radius: 4px;
  font-size: 12px;
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-word;
  max-height: 70vh;
  overflow: auto;
}
</style>
