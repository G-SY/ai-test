<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ArrowLeft, Download, Refresh } from '@element-plus/icons-vue'
import {
  authorAcceptanceTask,
  exportAcceptanceTask,
  getAcceptanceTask,
  planAcceptanceTask,
  type AcceptanceCaseItem,
  type AcceptanceTaskDetail
} from '@/api/acceptance'
import { useAuthStore } from '@/stores/auth'
import OperationLogTable from '@/components/OperationLogTable.vue'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const taskId = computed(() => Number(route.params.id))
const loading = ref(false)
const acting = ref<'' | 'plan' | 'author'>('')
const detail = ref<AcceptanceTaskDetail | null>(null)
const activeTab = ref('logs')

const statusMap: Record<string, { text: string; type: 'info' | 'warning' | 'success' | 'danger' | 'primary' }> = {
  CREATED: { text: '待拆分', type: 'info' },
  POINTS_READY: { text: '验收点就绪', type: 'warning' },
  CASES_READY: { text: '验收用例就绪', type: 'success' },
  FAILED: { text: '执行失败', type: 'danger' }
}

const priorityType: Record<string, 'danger' | 'warning' | 'info'> = {
  P0: 'danger',
  P1: 'warning',
  P2: 'info'
}

const actionLabels: Record<string, string> = {
  plan: '拆分验收点（调用模型）',
  author: '按模块生成验收用例（并行调用模型）'
}

async function load(showLoading = true) {
  if (showLoading) loading.value = true
  try {
    detail.value = await getAcceptanceTask(taskId.value)
  } catch {
    detail.value = null
  } finally {
    loading.value = false
  }
}

function back() {
  router.push('/eval/acceptance')
}

async function runPlan() {
  acting.value = 'plan'
  try {
    const updated = await planAcceptanceTask(taskId.value)
    ElMessage.success(updated.message || '验收点拆分完成')
    await load(false)
  } finally {
    acting.value = ''
  }
}

async function runAuthor() {
  acting.value = 'author'
  try {
    const updated = await authorAcceptanceTask(taskId.value)
    ElMessage.success(updated.message || '验收用例生成完成')
    await load(false)
  } finally {
    acting.value = ''
  }
}

async function downloadCases() {
  try {
    const file = await exportAcceptanceTask(taskId.value)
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

function stepsText(item: AcceptanceCaseItem) {
  return (item.steps || []).join(' → ')
}

onMounted(() => load())
</script>

<template>
  <div class="detail-page">
    <el-card shadow="never">
      <div class="header">
        <div class="header-left">
          <el-button :icon="ArrowLeft" @click="back">返回列表</el-button>
          <span class="page-title">{{ detail ? detail.task.title : '验收任务详情' }}</span>
          <template v-if="detail">
            <el-tag :type="statusMap[detail.task.status]?.type ?? 'info'" size="small">
              {{ statusMap[detail.task.status]?.text ?? detail.task.status }}
            </el-tag>
            <el-tag size="small" :type="detail.task.provider === 'LLM' ? 'success' : 'warning'">
              {{ detail.task.provider === 'LLM' ? '真实模型' : '演示数据' }}
            </el-tag>
            <span class="summary-item">模块 {{ detail.task.moduleCount }}</span>
            <span class="summary-item">验收点 {{ detail.task.pointCount }}</span>
            <span class="summary-item">用例 {{ detail.task.caseCount }}</span>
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
            拆分验收点
          </el-button>
          <el-button
            v-if="auth.hasPerm('eval:testcase:run')"
            type="primary"
            plain
            :loading="acting === 'author'"
            :disabled="!!acting || !detail?.task.pointCount"
            @click="runAuthor"
          >
            生成验收用例
          </el-button>
          <el-button
            v-if="detail?.task.caseCount"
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
      <div v-if="detail" class="meta-line">
        <span>变更说明文件：{{ detail.task.changeFileName }}（{{ detail.task.changeLineCount }} 行）</span>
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

          <el-tab-pane :label="'验收用例（' + detail.cases.length + '）'" name="cases">
            <el-table :data="detail.cases" border stripe size="small" empty-text="还没有验收用例，请点上方「生成验收用例」">
              <el-table-column prop="id" label="编号" width="130" />
              <el-table-column prop="title" label="标题" min-width="200" show-overflow-tooltip />
              <el-table-column label="优先级" width="80">
                <template #default="{ row }">
                  <el-tag size="small" :type="priorityType[row.priority] ?? 'info'">{{ row.priority }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="pointId" label="验收点" width="80" />
              <el-table-column prop="precondition" label="前置" min-width="150" show-overflow-tooltip />
              <el-table-column label="步骤" min-width="230">
                <template #default="{ row }">
                  <span class="cell-text">{{ stepsText(row) }}</span>
                </template>
              </el-table-column>
              <el-table-column prop="expected" label="期望" min-width="180" show-overflow-tooltip />
            </el-table>
          </el-tab-pane>

          <el-tab-pane :label="'验收点清单（' + detail.points.length + '）'" name="points">
            <div v-if="detail.modules.length" class="module-legend">
              <span class="legend-label">模块缩写：</span>
              <el-tag v-for="m in detail.modules" :key="m.abbr" size="small" class="legend-tag">
                {{ m.module }} = {{ m.abbr }}
              </el-tag>
            </div>
            <el-table :data="detail.points" border stripe size="small" empty-text="还没有验收点，请点上方「拆分验收点」">
              <el-table-column prop="id" label="验收点" width="90" />
              <el-table-column prop="module" label="模块" width="140" />
              <el-table-column prop="summary" label="说明" min-width="220" />
              <el-table-column prop="sourceQuote" label="来源原文" min-width="260" />
            </el-table>
          </el-tab-pane>

          <el-tab-pane label="变更说明" name="change">
            <pre class="change-text">{{ detail.changeText }}</pre>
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

.module-legend {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 10px;
}

.legend-label {
  font-size: 12px;
  color: #606266;
}

.cell-text {
  font-size: 12px;
  color: #606266;
  line-height: 1.5;
}

.change-text {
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
