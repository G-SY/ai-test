<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules, type UploadFile } from 'element-plus'
import { Plus, Refresh, Upload } from '@element-plus/icons-vue'
import {
  authorCaseTask,
  confirmCaseTask,
  createCaseTask,
  deleteCaseTask,
  exportCaseTask,
  pageCaseTasks,
  parseCaseFile,
  planCaseTask,
  type TestCaseItem,
  type TestCaseTask
} from '@/api/testcase'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const router = useRouter()
const loading = ref(false)
const submitting = ref(false)
const tasks = ref<TestCaseTask[]>([])
const total = ref(0)
const query = reactive({ page: 1, size: 10 })

const statusMap: Record<string, { text: string; type: 'info' | 'warning' | 'success' | 'danger' | 'primary' }> = {
  CREATED: { text: '待拆分', type: 'info' },
  POINTS_READY: { text: '需求点就绪', type: 'warning' },
  CASES_STAGED: { text: '用例待确认', type: 'warning' },
  CASES_READY: { text: '用例已入库', type: 'success' },
  FAILED: { text: '执行失败', type: 'danger' }
}

const priorityType: Record<string, 'danger' | 'warning' | 'info'> = {
  P0: 'danger',
  P1: 'warning',
  P2: 'info'
}

function providerLabel(row: TestCaseTask) {
  return row.provider === 'LLM' ? '真实模型' : '演示数据'
}

// ---------------------------------------------------------------- 列表
async function loadTasks() {
  loading.value = true
  try {
    const result = await pageCaseTasks({ page: query.page, size: query.size })
    tasks.value = result.items
    total.value = result.total
  } catch {
    // 错误提示由请求拦截器统一处理
  } finally {
    loading.value = false
  }
}

// ---------------------------------------------------------------- 新建任务
const createVisible = ref(false)
const createFormRef = ref<FormInstance>()
const createForm = reactive({ title: '', requirementFileName: 'requirement.md', requirementText: '' })
const createRules: FormRules = {
  title: [{ required: true, message: '请输入任务名称', trigger: 'blur' }],
  requirementText: [{ required: true, message: '请粘贴需求正文', trigger: 'blur' }]
}
const parsing = ref(false)

function openCreate() {
  createForm.title = ''
  createForm.requirementFileName = 'requirement.md'
  createForm.requirementText = ''
  createVisible.value = true
}

async function readUploadedFile(raw: File) {
  parsing.value = true
  try {
    const parsed = await parseCaseFile(raw)
    createForm.requirementText = parsed.text
    createForm.requirementFileName = parsed.fileName
    ElMessage.success('已读取 ' + parsed.fileName + '（' + parsed.lineCount + ' 行 / ' + parsed.charCount + ' 字），可在正文里预览修改')
  } catch {
    // 错误提示由请求拦截器统一处理
  } finally {
    parsing.value = false
  }
}

function handleFile(uploadFile: UploadFile) {
  if (uploadFile.raw) void readUploadedFile(uploadFile.raw)
}

async function submitCreate() {
  if (!createFormRef.value) return
  const valid = await createFormRef.value.validate().catch(() => false)
  if (!valid) return
  submitting.value = true
  try {
    await createCaseTask({
      title: createForm.title.trim(),
      requirementText: createForm.requirementText,
      requirementFileName: createForm.requirementFileName
    })
    ElMessage.success('任务已创建，可先「拆分需求点」')
    createVisible.value = false
    query.page = 1
    await loadTasks()
  } finally {
    submitting.value = false
  }
}

// --------------------------------------------------------------- 耗时动作状态
type RowAction = 'plan' | 'author' | 'confirm' | ''
const busy = reactive<{ id: number; action: RowAction }>({ id: 0, action: '' })
const actionLabels: Record<string, string> = {
  plan: '拆分需求点（调用模型）',
  author: '按模块生成测试用例（并行调用模型）',
  confirm: '确认用例入库'
}

function isBusy(row: TestCaseTask, action: RowAction) {
  return busy.id === row.id && busy.action === action
}

function rowBusy(row: TestCaseTask) {
  return busy.id === row.id && busy.action !== ''
}

async function runPlan(task: TestCaseTask) {
  busy.id = task.id
  busy.action = 'plan'
  try {
    const updated = await planCaseTask(task.id)
    ElMessage.success(updated.message || '需求点拆分完成')
    await loadTasks()
  } finally {
    if (busy.id === task.id) {
      busy.id = 0
      busy.action = ''
    }
  }
}

async function runAuthor(task: TestCaseTask) {
  busy.id = task.id
  busy.action = 'author'
  try {
    const updated = await authorCaseTask(task.id)
    ElMessage.success(updated.message || '测试用例已生成（暂存待确认）')
    await loadTasks()
  } finally {
    if (busy.id === task.id) {
      busy.id = 0
      busy.action = ''
    }
  }
}

async function runConfirm(task: TestCaseTask) {
  try {
    await ElMessageBox.confirm(
      '确认把「' + task.title + '」暂存的 ' + (task.stagedCaseCount || 0) + ' 条测试用例入库为持久态用例？' +
        (task.caseCount ? '当前已入库的 ' + task.caseCount + ' 条用例会被本次结果替换。' : ''),
      '确认入库',
      { type: 'info', confirmButtonText: '确认入库', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  busy.id = task.id
  busy.action = 'confirm'
  try {
    const updated = await confirmCaseTask(task.id)
    ElMessage.success(updated.message || '已确认入库')
    await loadTasks()
  } finally {
    if (busy.id === task.id) {
      busy.id = 0
      busy.action = ''
    }
  }
}

// ---------------------------------------------------------------- 详情
function openDetail(task: TestCaseTask) {
  router.push('/eval/testcase/' + task.id)
}

// ---------------------------------------------------------------- 导出 / 删除
async function downloadCases(task: TestCaseTask) {
  try {
    const file = await exportCaseTask(task.id)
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

async function removeTask(task: TestCaseTask) {
  try {
    await ElMessageBox.confirm('删除后需求点清单与测试用例都会一并删除，确定删除「' + task.title + '」？', '删除确认', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  try {
    await deleteCaseTask(task.id)
    ElMessage.success('已删除')
    await loadTasks()
  } catch {
    // 错误提示由请求拦截器统一处理
  }
}

function stepsText(item: TestCaseItem) {
  return (item.steps || []).join(' → ')
}

onMounted(loadTasks)
</script>

<template>
  <div class="testcase-page">
    <el-card shadow="never">
      <div class="toolbar">
        <div class="toolbar-left">
          <span class="page-title">测试用例生成</span>
          <el-tag size="small" type="info">需求文档 → 需求点清单 → 测试用例 → cases.md</el-tag>
        </div>
        <div class="toolbar-right">
          <el-button :icon="Refresh" @click="loadTasks">刷新</el-button>
          <el-button v-if="auth.hasPerm('eval:testcase:create')" type="primary" :icon="Plus" @click="openCreate">
            新建用例任务
          </el-button>
        </div>
      </div>

      <el-alert
        v-if="busy.action"
        type="info"
        :closable="false"
        show-icon
        class="busy-tip"
        :title="'正在执行「' + actionLabels[busy.action] + '」，耗时可能几分钟，请勿重复点击或关闭页面'"
        description="可以继续刷列表、查看其它任务；同一任务执行期间不允许重复触发或删除。"
      />

      <el-table v-loading="loading" :data="tasks" border stripe>
        <el-table-column prop="title" label="任务名称" min-width="180" show-overflow-tooltip />
        <el-table-column label="状态" width="120">
          <template #default="{ row }">
            <el-tag :type="statusMap[row.status]?.type ?? 'info'" size="small">
              {{ statusMap[row.status]?.text ?? row.status }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="提供方" width="100">
          <template #default="{ row }">
            <el-tag size="small" :type="row.provider === 'LLM' ? 'success' : 'warning'">
              {{ providerLabel(row) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="requirementLineCount" label="需求行数" width="100" />
        <el-table-column prop="moduleCount" label="模块" width="70" />
        <el-table-column prop="pointCount" label="需求点" width="80" />
        <el-table-column label="用例" width="130">
          <template #default="{ row }">
            <span>{{ row.caseCount }}</span>
            <el-tag v-if="row.stagedCaseCount" size="small" type="warning" effect="plain" class="staged-tag">
              +{{ row.stagedCaseCount }} 暂存
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="message" label="说明" min-width="220" show-overflow-tooltip />
        <el-table-column prop="updatedAt" label="更新时间" width="170" />
        <el-table-column label="操作" width="380" fixed="right">
          <template #default="{ row }">
            <el-button
              link
              type="primary"
              :loading="isBusy(row, 'plan')"
              :disabled="!auth.hasPerm('eval:testcase:run') || rowBusy(row)"
              @click="runPlan(row)"
            >
              拆分需求点
            </el-button>
            <el-button
              link
              type="primary"
              :loading="isBusy(row, 'author')"
              :disabled="!auth.hasPerm('eval:testcase:run') || rowBusy(row) || !row.pointCount"
              @click="runAuthor(row)"
            >
              生成用例
            </el-button>
            <el-button
              v-if="row.stagedCaseCount"
              link
              type="success"
              :loading="isBusy(row, 'confirm')"
              :disabled="!auth.hasPerm('eval:testcase:run') || rowBusy(row)"
              @click="runConfirm(row)"
            >
              确认入库
            </el-button>
            <el-button link @click="openDetail(row)">详情</el-button>
            <el-button
              link
              type="success"
              :disabled="rowBusy(row) || !row.caseCount || !!row.stagedCaseCount"
              @click="downloadCases(row)"
            >
              导出 cases.md
            </el-button>
            <el-button
              v-if="auth.hasPerm('eval:testcase:delete')"
              link
              type="danger"
              :disabled="rowBusy(row)"
              @click="removeTask(row)"
            >
              删除
            </el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="pager">
        <el-pagination
          v-model:current-page="query.page"
          v-model:page-size="query.size"
          :total="total"
          layout="total, prev, pager, next"
          @current-change="loadTasks"
        />
      </div>
    </el-card>

    <!-- 新建用例任务 -->
    <el-dialog v-model="createVisible" title="新建测试用例生成任务" width="720px">
      <el-form ref="createFormRef" :model="createForm" :rules="createRules" label-width="96px">
        <el-form-item label="任务名称" prop="title">
          <el-input v-model="createForm.title" placeholder="如：订单中心需求测试用例" />
        </el-form-item>
        <el-form-item label="需求文件">
          <div class="file-row">
            <el-input v-model="createForm.requirementFileName" placeholder="requirement.md" />
            <el-upload
              action="#"
              :auto-upload="false"
              :show-file-list="false"
              accept=".md,.markdown,.txt,.docx,.pdf"
              :on-change="handleFile"
            >
              <el-button :icon="Upload" :loading="parsing">上传文件</el-button>
            </el-upload>
          </div>
          <div class="field-tip">支持 .md / .txt / .docx / .pdf（最大 20MB）；上传后自动解析并填入下方正文，可再手动修改</div>
        </el-form-item>
        <el-form-item label="需求正文" prop="requirementText">
          <el-input
            v-model="createForm.requirementText"
            type="textarea"
            :rows="14"
            placeholder="粘贴需求文档全文，或点上方「上传文件」自动填入；建议用 Markdown 标题（## 模块名）分好模块，便于拆分需求点与模块缩写"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitCreate">创建</el-button>
      </template>
    </el-dialog>

  </div>
</template>

<style scoped>
.testcase-page {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
}

.toolbar-left {
  display: flex;
  align-items: center;
  gap: 10px;
}

.page-title {
  font-size: 16px;
  font-weight: 600;
}

.busy-tip {
  margin-bottom: 12px;
}

.staged-tag {
  margin-left: 4px;
}

.file-row {
  display: flex;
  gap: 8px;
  width: 100%;
}

.field-tip {
  margin-top: 4px;
  font-size: 12px;
  color: #909399;
  line-height: 1.5;
}

.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 12px;
}

.detail-body {
  min-height: 300px;
}

.detail-summary {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 12px;
}

.summary-item {
  font-size: 12px;
  color: #606266;
}

.summary-actions {
  margin-left: auto;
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
