<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules, type UploadFile } from 'element-plus'
import { Plus, Refresh, Upload } from '@element-plus/icons-vue'
import {
  createRunTask,
  deleteRunTask,
  exportRunReport,
  pageRunTasks,
  parseCasesFile,
  runTestTask,
  type RunTask
} from '@/api/testrun'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const router = useRouter()
const loading = ref(false)
const submitting = ref(false)
const tasks = ref<RunTask[]>([])
const total = ref(0)
const query = reactive({ page: 1, size: 10 })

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

function providerLabel(row: RunTask) {
  return row.provider === 'LLM' ? '浏览器执行' : '演示数据'
}

// ---------------------------------------------------------------- 列表
async function loadTasks() {
  loading.value = true
  try {
    const result = await pageRunTasks({ page: query.page, size: query.size })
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
const createForm = reactive({
  title: '',
  targetUrl: '',
  casesFileName: 'cases.md',
  casesMarkdown: '',
  assetsPath: '',
  loginAccount: '',
  loginPassword: '',
  allowIrreversible: false
})
const createRules: FormRules = {
  title: [{ required: true, message: '请输入任务名称', trigger: 'blur' }],
  targetUrl: [{ required: true, message: '请输入被测地址（没给地址不能执行）', trigger: 'blur' }],
  casesMarkdown: [{ required: true, message: '请粘贴或上传 cases.md', trigger: 'blur' }]
}
const parsing = ref(false)

function openCreate() {
  createForm.title = ''
  createForm.targetUrl = ''
  createForm.casesFileName = 'cases.md'
  createForm.casesMarkdown = ''
  createForm.assetsPath = ''
  createForm.loginAccount = ''
  createForm.loginPassword = ''
  createForm.allowIrreversible = false
  createVisible.value = true
}

async function readUploadedFile(raw: File) {
  parsing.value = true
  try {
    const parsed = await parseCasesFile(raw)
    createForm.casesMarkdown = parsed.text
    createForm.casesFileName = parsed.fileName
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
    await createRunTask({
      title: createForm.title.trim(),
      targetUrl: createForm.targetUrl.trim(),
      casesMarkdown: createForm.casesMarkdown,
      casesFileName: createForm.casesFileName,
      assetsPath: createForm.assetsPath.trim() || undefined,
      loginAccount: createForm.loginAccount.trim() || undefined,
      loginPassword: createForm.loginPassword.trim() || undefined,
      allowIrreversible: createForm.allowIrreversible
    })
    ElMessage.success('任务已创建，可点「执行用例」')
    createVisible.value = false
    query.page = 1
    await loadTasks()
  } finally {
    submitting.value = false
  }
}

// --------------------------------------------------------------- 执行状态
type RowAction = 'run' | ''
const busy = reactive<{ id: number; action: RowAction }>({ id: 0, action: '' })
const actionLabels: Record<string, string> = {
  run: '逐条执行用例（浏览器操作 + 模型判定）'
}

function isBusy(row: RunTask, action: RowAction) {
  return busy.id === row.id && busy.action === action
}

function rowBusy(row: RunTask) {
  return busy.id === row.id && busy.action !== ''
}

async function runTask(task: RunTask) {
  busy.id = task.id
  busy.action = 'run'
  try {
    const updated = await runTestTask(task.id)
    ElMessage.success(updated.message || '执行完成')
    await loadTasks()
  } finally {
    if (busy.id === task.id) {
      busy.id = 0
      busy.action = ''
    }
  }
}

// ---------------------------------------------------------------- 详情
function openDetail(task: RunTask) {
  router.push('/eval/testrun/' + task.id)
}

// ---------------------------------------------------------------- 导出 / 删除
async function downloadReport(task: RunTask) {
  try {
    const file = await exportRunReport(task.id)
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

async function removeTask(task: RunTask) {
  try {
    await ElMessageBox.confirm('删除后执行结果与报告都会一并删除，确定删除「' + task.title + '」？', '删除确认', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  try {
    await deleteRunTask(task.id)
    ElMessage.success('已删除')
    await loadTasks()
  } catch {
    // 错误提示由请求拦截器统一处理
  }
}

onMounted(loadTasks)
</script>

<template>
  <div class="run-page">
    <el-card shadow="never">
      <div class="toolbar">
        <div class="toolbar-left">
          <span class="page-title">用例执行</span>
          <el-tag size="small" type="info">cases.md + 被测地址 → 逐条执行 → 执行报告</el-tag>
        </div>
        <div class="toolbar-right">
          <el-button :icon="Refresh" @click="loadTasks">刷新</el-button>
          <el-button v-if="auth.hasPerm('eval:testrun:create')" type="primary" :icon="Plus" @click="openCreate">
            新建执行任务
          </el-button>
        </div>
      </div>

      <el-alert
        v-if="busy.action"
        type="info"
        :closable="false"
        show-icon
        class="busy-tip"
        :title="'正在执行「' + actionLabels[busy.action] + '」，逐条用例都要操作浏览器并调用模型，耗时可能几分钟，请勿重复点击或关闭页面'"
        description="可以继续刷列表、查看其它任务；同一任务执行期间不允许重复触发或删除。"
      />

      <el-table v-loading="loading" :data="tasks" border stripe>
        <el-table-column prop="title" label="任务名称" min-width="170" show-overflow-tooltip />
        <el-table-column label="状态" width="105">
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
        <el-table-column prop="targetUrl" label="被测地址" min-width="180" show-overflow-tooltip />
        <el-table-column prop="caseCount" label="用例" width="70" />
        <el-table-column prop="passCount" label="通过" width="70" />
        <el-table-column prop="failCount" label="失败" width="70" />
        <el-table-column prop="blockedCount" label="阻塞" width="70" />
        <el-table-column prop="passRate" label="通过率" width="85" />
        <el-table-column prop="message" label="说明" min-width="200" show-overflow-tooltip />
        <el-table-column prop="updatedAt" label="更新时间" width="170" />
        <el-table-column label="操作" width="300" fixed="right">
          <template #default="{ row }">
            <el-button
              link
              type="primary"
              :loading="isBusy(row, 'run')"
              :disabled="!auth.hasPerm('eval:testrun:run') || rowBusy(row)"
              @click="runTask(row)"
            >
              执行用例
            </el-button>
            <el-button link @click="openDetail(row)">详情</el-button>
            <el-button
              link
              type="success"
              :disabled="rowBusy(row) || row.status !== 'REPORT_READY'"
              @click="downloadReport(row)"
            >
              导出报告
            </el-button>
            <el-button
              v-if="auth.hasPerm('eval:testrun:delete')"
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

    <!-- 新建执行任务 -->
    <el-dialog v-model="createVisible" title="新建用例执行任务" width="760px">
      <el-form ref="createFormRef" :model="createForm" :rules="createRules" label-width="110px">
        <el-form-item label="任务名称" prop="title">
          <el-input v-model="createForm.title" placeholder="如：登录页用例执行" />
        </el-form-item>
        <el-form-item label="被测地址" prop="targetUrl">
          <el-input v-model="createForm.targetUrl" placeholder="如：http://localhost:5174/login" />
          <div class="field-tip">必填：没给地址不能执行（对应 skill 的输入契约，不猜地址）</div>
        </el-form-item>
        <el-form-item label="用例文件">
          <div class="file-row">
            <el-input v-model="createForm.casesFileName" placeholder="cases.md" />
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
          <div class="field-tip">支持 .md / .txt / .docx / .pdf；上传后自动解析并填入下方用例原文，可再手动修改</div>
        </el-form-item>
        <el-form-item label="用例原文" prop="casesMarkdown">
          <el-input
            v-model="createForm.casesMarkdown"
            type="textarea"
            :rows="12"
            placeholder="粘贴 test-case-writer / acceptance-case-writer 导出的 cases.md（表头需含：编号 / 标题 / 优先级 / 前置 / 步骤 / 期望）"
          />
        </el-form-item>
        <el-form-item label="测试素材目录">
          <el-input v-model="createForm.assetsPath" placeholder="可选：上传文件类用例需要，如 /tmp/avatar-demo/img" />
          <div class="field-tip">步骤里要上传文件但没给素材目录时，该条直接标「阻塞」，不猜文件</div>
        </el-form-item>
        <el-form-item label="登录账号">
          <div class="file-row">
            <el-input v-model="createForm.loginAccount" placeholder="可选：被测系统账号" />
            <el-input v-model="createForm.loginPassword" placeholder="可选：密码" show-password />
          </div>
          <div class="field-tip">给了账号密码时，浏览器遇到登录页会先自动登录再执行用例；密码明文存本地库，仅用于内网测试环境</div>
        </el-form-item>
        <el-form-item label="不可逆动作">
          <el-switch v-model="createForm.allowIrreversible" />
          <span class="switch-tip">允许在测试环境执行删除 / 支付 / 提交订单 / 发短信等不可逆动作</span>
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
.run-page {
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

.switch-tip {
  margin-left: 10px;
  font-size: 12px;
  color: #909399;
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
