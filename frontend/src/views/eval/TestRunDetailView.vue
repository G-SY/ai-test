<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ArrowLeft, Download, Refresh } from '@element-plus/icons-vue'
import { exportRunReport, getRunTask, runTestTask, type RunCase, type RunTaskDetail } from '@/api/testrun'
import { useAuthStore } from '@/stores/auth'
import OperationLogTable from '@/components/OperationLogTable.vue'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const taskId = computed(() => Number(route.params.id))
const loading = ref(false)
const running = ref(false)
const detail = ref<RunTaskDetail | null>(null)
const activeTab = ref('logs')

const statusMap: Record<string, { text: string; type: 'info' | 'warning' | 'success' | 'danger' | 'primary' }> = {
  CREATED: { text: '待执行', type: 'info' },
  REPORT_READY: { text: '报告就绪', type: 'success' },
  FAILED: { text: '执行失败', type: 'danger' }
}

const conclusionType: Record<string, 'success' | 'danger' | 'warning' | 'info'> = {
  通过: 'success',
  失败: 'danger',
  阻塞: 'warning'
}

async function load(showLoading = true) {
  if (showLoading) loading.value = true
  try {
    detail.value = await getRunTask(taskId.value)
  } catch {
    detail.value = null
  } finally {
    loading.value = false
  }
}

function back() {
  router.push('/eval/testrun')
}

async function runTask() {
  running.value = true
  try {
    const updated = await runTestTask(taskId.value)
    ElMessage.success(updated.message || '执行完成')
    await load(false)
  } finally {
    running.value = false
  }
}

async function downloadReport() {
  try {
    const file = await exportRunReport(taskId.value)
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

function stepsText(item: RunCase) {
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
          <span class="page-title">{{ detail ? detail.task.title : '用例执行任务详情' }}</span>
          <template v-if="detail">
            <el-tag :type="statusMap[detail.task.status]?.type ?? 'info'" size="small">
              {{ statusMap[detail.task.status]?.text ?? detail.task.status }}
            </el-tag>
            <el-tag size="small" :type="detail.task.provider === 'LLM' ? 'success' : 'warning'">
              {{ detail.task.provider === 'LLM' ? '浏览器执行' : '演示数据' }}
            </el-tag>
            <span class="summary-item">用例 {{ detail.task.caseCount }}</span>
            <span class="summary-item">通过 {{ detail.task.passCount }}</span>
            <span class="summary-item">失败 {{ detail.task.failCount }}</span>
            <span class="summary-item">阻塞 {{ detail.task.blockedCount }}</span>
            <span class="summary-item">通过率 {{ detail.task.passRate }}</span>
          </template>
        </div>
        <div class="header-right">
          <el-button :icon="Refresh" @click="load()">刷新</el-button>
          <el-button
            v-if="auth.hasPerm('eval:testrun:run')"
            type="primary"
            :loading="running"
            :disabled="running"
            @click="runTask"
          >
            执行用例
          </el-button>
          <el-button
            v-if="detail?.reportMarkdown"
            type="success"
            :icon="Download"
            @click="downloadReport"
          >
            导出执行报告
          </el-button>
        </div>
      </div>

      <div v-if="detail" class="status-line">
        <span class="status-label">最近状态：</span>{{ detail.task.message }}
      </div>
      <div v-if="detail" class="meta-line">
        <span>被测地址：{{ detail.task.targetUrl }}</span>
        <span>用例文件：{{ detail.task.casesFileName || 'cases.md' }}</span>
        <span>测试素材目录：{{ detail.assetsPath || '-' }}</span>
        <span>允许不可逆动作：{{ detail.allowIrreversible ? '是' : '否' }}</span>
        <span>创建人：{{ detail.task.createdBy || '-' }}</span>
        <span>更新时间：{{ detail.task.updatedAt }}</span>
      </div>

      <el-alert
        v-if="running"
        type="info"
        :closable="false"
        show-icon
        class="busy-tip"
        title="正在逐条执行用例（浏览器操作 + 模型判定），耗时可能几分钟，请勿重复点击或关闭页面"
        description="每条用例都会单独记一条操作记录；执行完可在「操作记录」页签查看耗时与结果。"
      />
    </el-card>

    <el-card v-loading="loading" shadow="never">
      <template v-if="detail">
        <el-tabs v-model="activeTab">
          <el-tab-pane :label="'操作记录（' + detail.logs.length + '）'" name="logs">
            <OperationLogTable :logs="detail.logs" llm-label="浏览器执行" />
          </el-tab-pane>

          <el-tab-pane :label="'执行结果（' + detail.results.length + '）'" name="results">
            <el-table :data="detail.results" border stripe size="small" empty-text="还没有执行结果，请点上方「执行用例」">
              <el-table-column prop="id" label="编号" width="140" />
              <el-table-column label="结论" width="80">
                <template #default="{ row }">
                  <el-tag size="small" :type="conclusionType[row.conclusion] ?? 'info'">{{ row.conclusion }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="actual" label="实际结果" min-width="300" show-overflow-tooltip />
              <el-table-column prop="evidence" label="页面证据" min-width="200" show-overflow-tooltip />
              <el-table-column prop="screenshotPath" label="截图路径" min-width="220" show-overflow-tooltip />
            </el-table>
          </el-tab-pane>

          <el-tab-pane :label="'用例清单（' + detail.cases.length + '）'" name="cases">
            <el-table :data="detail.cases" border stripe size="small" empty-text="没有解析到用例">
              <el-table-column prop="id" label="编号" width="150" />
              <el-table-column prop="title" label="标题" min-width="190" show-overflow-tooltip />
              <el-table-column prop="priority" label="优先级" width="70" />
              <el-table-column prop="precondition" label="前置" min-width="140" show-overflow-tooltip />
              <el-table-column label="步骤" min-width="220">
                <template #default="{ row }">
                  <span class="cell-text">{{ stepsText(row) }}</span>
                </template>
              </el-table-column>
              <el-table-column prop="expected" label="期望" min-width="170" show-overflow-tooltip />
            </el-table>
          </el-tab-pane>

          <el-tab-pane label="执行报告" name="report">
            <pre class="report-text">{{ detail.reportMarkdown || '还没有执行报告，请点上方「执行用例」' }}</pre>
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

.cell-text {
  font-size: 12px;
  color: #606266;
  line-height: 1.5;
}

.report-text {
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
