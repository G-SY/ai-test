<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules, type UploadFile } from 'element-plus'
import { Plus, Refresh, Upload } from '@element-plus/icons-vue'
import {
  authorEvalTask,
  createEvalTask,
  deleteEvalTask,
  getEvalTask,
  judgeEvalTask,
  pageEvalTasks,
  parseEvalFile,
  planEvalTask,
  reviewEvalTask,
  updateEvalRubric,
  type Checkpoint,
  type DomainRubric,
  type EvalDomain,
  type EvalTask,
  type EvalTaskDetail,
  type ReviewFinding
} from '@/api/eval'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const loading = ref(false)
const submitting = ref(false)
const tasks = ref<EvalTask[]>([])
const total = ref(0)
const query = reactive({ page: 1, size: 10 })

const statusMap: Record<string, { text: string; type: 'info' | 'warning' | 'success' | 'danger' | 'primary' }> = {
  CREATED: { text: '待生成', type: 'info' },
  PLANNED: { text: '已规划', type: 'warning' },
  RUBRIC_READY: { text: '要点就绪', type: 'primary' },
  JUDGED: { text: '已校验', type: 'success' },
  FAILED: { text: '执行失败', type: 'danger' }
}

// ---------------------------------------------------------------- 新建任务
const createVisible = ref(false)
const createFormRef = ref<FormInstance>()
const createForm = reactive({ title: '', prdFileName: 'spec.md', prdText: '' })
const createRules: FormRules = {
  title: [{ required: true, message: '请输入任务名称', trigger: 'blur' }],
  prdText: [{ required: true, message: '请粘贴 PRD 正文', trigger: 'blur' }]
}

// 上传文件解析（PRD 与候选共用）：解析结果回填到对应文本框，用户可预览修改
const parsingPrd = ref(false)
const parsingCandidate = ref(false)

async function readUploadedFile(raw: File, target: 'prd' | 'candidate') {
  const parsing = target === 'prd' ? parsingPrd : parsingCandidate
  parsing.value = true
  try {
    const parsed = await parseEvalFile(raw)
    if (target === 'prd') {
      createForm.prdText = parsed.text
      createForm.prdFileName = parsed.fileName
    } else {
      judgeForm.candidateText = parsed.text
      judgeForm.candidateFileName = parsed.fileName
    }
    ElMessage.success('已读取 ' + parsed.fileName + '（' + parsed.lineCount + ' 行 / ' + parsed.charCount + ' 字），可在正文里预览修改')
  } catch {
    // 错误提示由请求拦截器统一处理
  } finally {
    parsing.value = false
  }
}

function handlePrdFile(uploadFile: UploadFile) {
  if (uploadFile.raw) void readUploadedFile(uploadFile.raw, 'prd')
}

function handleCandidateFile(uploadFile: UploadFile) {
  if (uploadFile.raw) void readUploadedFile(uploadFile.raw, 'candidate')
}

// ---------------------------------------------------------------- 校验候选
const judgeVisible = ref(false)
const judgeForm = reactive({ id: 0, title: '', candidateFileName: 'candidate.md', candidateText: '' })

// ---------------------------------------------------------------- 详情
const detailVisible = ref(false)
const detailLoading = ref(false)
const detail = ref<EvalTaskDetail | null>(null)
const expandedDomains = ref<string[]>([])

// ---------------------------------------------------------------- 编辑要点
type DimKey = 'trigger' | 'precondition' | 'behavior' | 'constraint' | 'result' | 'permission'
const DIMS: Array<{ key: DimKey; label: string }> = [
  { key: 'trigger', label: '触发' },
  { key: 'precondition', label: '前置' },
  { key: 'behavior', label: '行为' },
  { key: 'constraint', label: '约束' },
  { key: 'result', label: '结果' },
  { key: 'permission', label: '权限' }
]

interface EditableCheckpoint {
  groupId: string
  id: string
  title: string
  background: string
  dims: Record<DimKey, string>
  anchors: string
}

const editVisible = ref(false)
const editSaving = ref(false)
const editTaskId = ref(0)
const editDomain = ref<EvalDomain | null>(null)
const editDomainTitle = ref('')
const editCheckpoints = ref<EditableCheckpoint[]>([])

// --------------------------------------------------------------- 耗时动作状态
type RowAction = 'plan' | 'author' | 'review' | ''
const busy = reactive<{ id: number; action: RowAction }>({ id: 0, action: '' })
const actionLabels: Record<string, string> = {
  plan: '规划领域（调用模型）',
  author: '生成评测要点（多领域并行调用模型）',
  review: 'AI 审计（逐领域调用模型）'
}

function isBusy(row: EvalTask, action: RowAction) {
  return busy.id === row.id && busy.action === action
}

function rowBusy(row: EvalTask) {
  return busy.id === row.id && busy.action !== ''
}

// ------------------------------------------------------------ AI 自审（只读意见）
const ignoredFindings = ref<Set<string>>(new Set())

async function runReview(task: EvalTask) {
  busy.id = task.id
  busy.action = 'review'
  try {
    detail.value = await reviewEvalTask(task.id)
    ElMessage.success(detail.value.task.message || '自审完成')
    await loadTasks()
    detailVisible.value = true
    expandedDomains.value = detail.value.domains.length ? [detail.value.domains[0].domainId] : []
  } finally {
    if (busy.id === task.id) {
      busy.id = 0
      busy.action = ''
    }
  }
}

const severityType: Record<string, 'danger' | 'warning' | 'info' | 'primary'> = {
  P0: 'danger',
  P1: 'danger',
  P2: 'warning',
  P3: 'info'
}

function findingKey(domain: EvalDomain, finding: ReviewFinding) {
  return `${domain.domainId}:${finding.id}`
}

function ignoreFinding(domain: EvalDomain, finding: ReviewFinding) {
  ignoredFindings.value.add(findingKey(domain, finding))
  ignoredFindings.value = new Set(ignoredFindings.value)
}

/**
 * 采纳：把建议填进编辑弹窗（不落库）。人核对后点保存才真正生效。
 */
function adoptFinding(domain: EvalDomain, finding: ReviewFinding) {
  if (!finding.suggestedField || !finding.suggestedText) {
    ElMessage.info('这条意见没有可直接填入的建议，请手工修改')
    openEdit(domain)
    return
  }
  openEdit(domain)
  const target = editCheckpoints.value.find((cp) => cp.id === finding.checkpointId)
  const field = finding.suggestedField

  if (field === 'new_checkpoint' || !target) {
    editCheckpoints.value.push({
      groupId: domain.rubric?.groups[0]?.groupId ?? `${domain.domainId}-G1`,
      id: `${domain.letter}${String(editCheckpoints.value.length + 1).padStart(2, '0')}`,
      title: finding.suggestedText,
      background: finding.issue,
      dims: { trigger: '', precondition: '', behavior: finding.suggestedText, constraint: '', result: '', permission: '' },
      anchors: finding.evidence ?? ''
    })
  } else if (field === 'title') {
    target.title = finding.suggestedText
  } else if (field === 'background') {
    target.background = finding.suggestedText
  } else if (field === 'anchors') {
    target.anchors = finding.suggestedText
  } else {
    const dim = field as DimKey
    const current = target.dims[dim]
    target.dims[dim] = current ? `${current}\n${finding.suggestedText}` : finding.suggestedText
  }
  ElMessage.success('建议已填入编辑弹窗，请核对后保存')
}

function openEdit(domain: EvalDomain) {
  if (!domain.rubric) {
    ElMessage.warning('该领域还没有生成要点')
    return
  }
  editTaskId.value = detail.value?.task.id ?? 0
  editDomain.value = domain
  editDomainTitle.value = domain.rubric.title
  editCheckpoints.value = domain.rubric.groups.flatMap((group) =>
    group.checkpoints.map((cp) => ({
      groupId: group.groupId,
      id: cp.id,
      title: cp.title,
      background: cp.background,
      dims: {
        trigger: (cp.criteria.trigger ?? []).join('\n'),
        precondition: (cp.criteria.precondition ?? []).join('\n'),
        behavior: (cp.criteria.behavior ?? []).join('\n'),
        constraint: (cp.criteria.constraint ?? []).join('\n'),
        result: (cp.criteria.result ?? []).join('\n'),
        permission: (cp.criteria.permission ?? []).join('\n')
      },
      anchors: cp.anchors.map((a) => `${a.file}:${a.start}-${a.end}`).join('\n')
    }))
  )
  editVisible.value = true
}

function toLines(text: string): string[] {
  return text
    .split('\n')
    .map((line) => line.trim())
    .filter(Boolean)
}

function parseAnchors(text: string) {
  const result: Array<{ file: string; start: number; end: number }> = []
  for (const raw of text.split(/[\n;；]/)) {
    const token = raw.trim()
    if (!token) continue
    const match = token.match(/^(.+?):(\d+)(?:-(\d+))?$/)
    if (!match) {
      throw new Error(`锚点格式不对：${token}（应为 spec.md:3-5）`)
    }
    const start = Number(match[2])
    const end = match[3] ? Number(match[3]) : start
    result.push({ file: match[1].trim(), start, end })
  }
  return result
}

function addCheckpoint() {
  if (!editDomain.value) return
  const groupId = editDomain.value.rubric!.groups[0].groupId
  const letter = editDomain.value.letter
  editCheckpoints.value.push({
    groupId,
    id: `${letter}${String(editCheckpoints.value.length + 1).padStart(2, '0')}`,
    title: '',
    background: '',
    dims: { trigger: '', precondition: '', behavior: '', constraint: '', result: '', permission: '' },
    anchors: ''
  })
}

function removeCheckpoint(index: number) {
  editCheckpoints.value.splice(index, 1)
}

async function saveRubric() {
  const domain = editDomain.value
  if (!domain?.rubric) return
  if (!editCheckpoints.value.length) {
    ElMessage.warning('至少保留一条检查点')
    return
  }
  editSaving.value = true
  try {
    // 重新编号，保证 A01、A02… 连续（后端校验器要求）
    const normalized = editCheckpoints.value.map((cp, index) => ({
      ...cp,
      id: `${domain.letter}${String(index + 1).padStart(2, '0')}`
    }))

    const toCheckpoint = (cp: EditableCheckpoint): Checkpoint => ({
      id: cp.id,
      title: cp.title.trim(),
      priorityCandidate: false,
      background: cp.background.trim(),
      criteria: {
        trigger: toLines(cp.dims.trigger),
        precondition: toLines(cp.dims.precondition),
        behavior: toLines(cp.dims.behavior),
        constraint: toLines(cp.dims.constraint),
        result: toLines(cp.dims.result),
        permission: toLines(cp.dims.permission)
      },
      anchors: parseAnchors(cp.anchors)
    })

    const groups = domain.rubric.groups
      .map((group) => ({
        ...group,
        checkpoints: normalized.filter((cp) => cp.groupId === group.groupId).map(toCheckpoint)
      }))
      .filter((group) => group.checkpoints.length)

    const payload: DomainRubric = {
      ...domain.rubric,
      title: editDomainTitle.value.trim() || domain.rubric.title,
      groups
    }

    detail.value = await updateEvalRubric(editTaskId.value, domain.domainId, payload)
    ElMessage.success('已保存，原校验结果已失效')
    editVisible.value = false
    await loadTasks()
  } catch (error) {
    const message = error instanceof Error ? error.message : '保存失败'
    if (message.includes('锚点格式')) {
      ElMessage.error(message)
    }
  } finally {
    editSaving.value = false
  }
}

function providerLabel(task: EvalTask) {
  return task.provider === 'LLM' ? '真实模型' : '演示数据'
}

onMounted(loadTasks)

async function loadTasks() {
  loading.value = true
  try {
    const data = await pageEvalTasks({ page: query.page, size: query.size })
    tasks.value = data.items
    total.value = data.total
  } finally {
    loading.value = false
  }
}

function openCreate() {
  createForm.title = ''
  createForm.prdFileName = 'spec.md'
  createForm.prdText = ''
  createVisible.value = true
}

async function submitCreate() {
  if (!createFormRef.value) return
  const valid = await createFormRef.value.validate().catch(() => false)
  if (!valid) return
  submitting.value = true
  try {
    await createEvalTask({ ...createForm })
    ElMessage.success('任务已创建，可开始规划领域')
    createVisible.value = false
    await loadTasks()
  } finally {
    submitting.value = false
  }
}

async function runPlan(task: EvalTask) {
  busy.id = task.id
  busy.action = 'plan'
  try {
    const result = await planEvalTask(task.id)
    ElMessage.success(result.message || '领域规划完成')
    await loadTasks()
  } finally {
    if (busy.id === task.id) {
      busy.id = 0
      busy.action = ''
    }
  }
}

async function runAuthor(task: EvalTask) {
  busy.id = task.id
  busy.action = 'author'
  try {
    const result = await authorEvalTask(task.id)
    ElMessage.success(result.message || '评测要点已生成')
    await loadTasks()
  } finally {
    if (busy.id === task.id) {
      busy.id = 0
      busy.action = ''
    }
  }
}

function openJudge(task: EvalTask) {
  judgeForm.id = task.id
  judgeForm.title = task.title
  judgeForm.candidateFileName = 'candidate.md'
  judgeForm.candidateText = ''
  judgeVisible.value = true
}

async function submitJudge() {
  if (!judgeForm.candidateText.trim()) {
    ElMessage.warning('请粘贴候选规范需求正文')
    return
  }
  submitting.value = true
  try {
    const result = await judgeEvalTask(judgeForm.id, {
      candidateText: judgeForm.candidateText,
      candidateFileName: judgeForm.candidateFileName
    })
    ElMessage.success(result.message || '校验完成')
    judgeVisible.value = false
    await loadTasks()
    await openDetail(result)
  } finally {
    submitting.value = false
  }
}

async function openDetail(task: EvalTask) {
  detailVisible.value = true
  detailLoading.value = true
  try {
    detail.value = await getEvalTask(task.id)
    // 默认展开第一个领域，避免打开抽屉后一片空白
    expandedDomains.value = detail.value.domains.length ? [detail.value.domains[0].domainId] : []
  } finally {
    detailLoading.value = false
  }
}

async function removeTask(task: EvalTask) {
  await ElMessageBox.confirm(`确认删除评测任务「${task.title}」？`, '删除确认', { type: 'warning' })
  await deleteEvalTask(task.id)
  ElMessage.success('已删除')
  await loadTasks()
}

function itemsOf(domain: EvalDomain) {
  return domain.rubric?.groups.flatMap((g) => g.checkpoints) ?? []
}

function verdictOf(domain: EvalDomain, checkpointId: string) {
  return domain.report?.items.find((item) => item.itemId === checkpointId)
}

function criteriaText(cp: { criteria: Record<string, string[]> }) {
  const labels: Array<[string, string]> = [
    ['trigger', '触发'],
    ['precondition', '前置'],
    ['behavior', '行为'],
    ['constraint', '约束'],
    ['result', '结果'],
    ['permission', '权限']
  ]
  return labels
    .filter(([key]) => (cp.criteria[key] ?? []).length)
    .map(([key, label]) => `${label}：${cp.criteria[key].join('；')}`)
    .join('\n')
}

function anchorsText(anchors: Array<{ file: string; start: number; end: number }>) {
  return anchors.map((a) => `${a.file}:${a.start}-${a.end}`).join('；')
}

function partsText(parts?: number) {
  return parts === null || parts === undefined ? '—' : `${Math.round(parts * 100)}%`
}
</script>

<template>
  <div class="eval-page">
    <el-card shadow="never">
      <div class="toolbar">
        <div class="toolbar-left">
          <span class="page-title">规范需求评测</span>
          <el-tag size="small" type="info">PRD → 评测要点 → 候选校验</el-tag>
        </div>
        <div class="toolbar-right">
          <el-button :icon="Refresh" @click="loadTasks">刷新</el-button>
          <el-button v-if="auth.hasPerm('eval:requirement:create')" type="primary" :icon="Plus" @click="openCreate">
            新建评测任务
          </el-button>
        </div>
      </div>

      <el-alert
        v-if="busy.action"
        type="info"
        :closable="false"
        show-icon
        class="busy-tip"
        :title="`正在执行「${actionLabels[busy.action]}」，耗时可能几分钟，请勿重复点击或关闭页面`"
        description="可以继续刷列表、查看其它任务；同一任务执行期间不允许重复触发或删除。"
      />

      <el-table v-loading="loading" :data="tasks" border stripe>
        <el-table-column prop="title" label="任务名称" min-width="180" show-overflow-tooltip />
        <el-table-column label="状态" width="110">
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
        <el-table-column prop="prdLineCount" label="PRD 行数" width="100" />
        <el-table-column prop="domainCount" label="领域" width="70" />
        <el-table-column prop="checkpointCount" label="要点" width="70" />
        <el-table-column label="通过率" width="90">
          <template #default="{ row }">{{ partsText(row.parts) }}</template>
        </el-table-column>
        <el-table-column prop="message" label="说明" min-width="200" show-overflow-tooltip />
        <el-table-column prop="updatedAt" label="更新时间" width="170" />
        <el-table-column label="操作" width="290" fixed="right">
          <template #default="{ row }">
            <el-button
              link
              type="primary"
              :loading="isBusy(row, 'plan')"
              :disabled="!auth.hasPerm('eval:requirement:run') || rowBusy(row)"
              @click="runPlan(row)"
            >
              规划领域
            </el-button>
            <el-button
              link
              type="primary"
              :loading="isBusy(row, 'author')"
              :disabled="!auth.hasPerm('eval:requirement:run') || rowBusy(row)"
              @click="runAuthor(row)"
            >
              生成要点
            </el-button>
            <el-button
              link
              type="warning"
              :loading="isBusy(row, 'review')"
              :disabled="!auth.hasPerm('eval:requirement:review') || !row.checkpointCount || rowBusy(row)"
              @click="runReview(row)"
            >
              AI 审计
            </el-button>
            <el-button
              link
              type="success"
              :disabled="!auth.hasPerm('eval:requirement:run') || rowBusy(row) || (row.status !== 'RUBRIC_READY' && row.status !== 'JUDGED')"
              @click="openJudge(row)"
            >
              校验候选
            </el-button>
            <el-button link @click="openDetail(row)">详情</el-button>
            <el-button
              v-if="auth.hasPerm('eval:requirement:delete')"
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

    <!-- 新建任务 -->
    <el-dialog v-model="createVisible" title="新建规范需求评测任务" width="720px">
      <el-form ref="createFormRef" :model="createForm" :rules="createRules" label-width="96px">
        <el-form-item label="任务名称" prop="title">
          <el-input v-model="createForm.title" placeholder="如：EHS 管理系统需求设计评测" />
        </el-form-item>
        <el-form-item label="PRD 文件">
          <div class="file-row">
            <el-input v-model="createForm.prdFileName" placeholder="spec.md" />
            <el-upload
              action="#"
              :auto-upload="false"
              :show-file-list="false"
              accept=".md,.markdown,.txt,.docx,.pdf"
              :on-change="handlePrdFile"
            >
              <el-button :icon="Upload" :loading="parsingPrd">上传文件</el-button>
            </el-upload>
          </div>
          <div class="field-tip">支持 .md / .txt / .docx / .pdf（最大 20MB）；上传后自动解析并填入下方正文，可再手动修改</div>
        </el-form-item>
        <el-form-item label="PRD 正文" prop="prdText">
          <el-input
            v-model="createForm.prdText"
            type="textarea"
            :rows="14"
            placeholder="粘贴 PRD / 规范需求全文，或点上方「上传文件」自动填入；评测要点会带行号回溯到这里"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitCreate">创建</el-button>
      </template>
    </el-dialog>

    <!-- 校验候选 -->
    <el-dialog v-model="judgeVisible" :title="`校验候选：${judgeForm.title}`" width="720px">
      <el-form label-width="96px">
        <el-form-item label="候选文件">
          <div class="file-row">
            <el-input v-model="judgeForm.candidateFileName" placeholder="candidate.md" />
            <el-upload
              action="#"
              :auto-upload="false"
              :show-file-list="false"
              accept=".md,.markdown,.txt,.docx,.pdf"
              :on-change="handleCandidateFile"
            >
              <el-button :icon="Upload" :loading="parsingCandidate">上传文件</el-button>
            </el-upload>
          </div>
          <div class="field-tip">支持 .md / .txt / .docx / .pdf（最大 20MB）；上传后自动解析并填入下方正文，可再手动修改</div>
        </el-form-item>
        <el-form-item label="候选正文">
          <el-input
            v-model="judgeForm.candidateText"
            type="textarea"
            :rows="14"
            placeholder="粘贴待评测的候选规范需求全文，或点上方「上传文件」自动填入"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="judgeVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitJudge">开始校验</el-button>
      </template>
    </el-dialog>

    <!-- 编辑要点 -->
    <el-dialog v-model="editVisible" :title="`编辑要点：领域 ${editDomain?.letter ?? ''} ${editDomainTitle}`" width="860px" top="6vh">
      <el-form label-width="90px" class="edit-form">
        <el-form-item label="领域名称">
          <el-input v-model="editDomainTitle" placeholder="领域名称" />
        </el-form-item>
      </el-form>

      <div v-for="(cp, index) in editCheckpoints" :key="index" class="cp-card">
        <div class="cp-head">
          <span class="cp-id">{{ cp.id }}</span>
          <span class="cp-tip">检查点 {{ index + 1 }} / {{ editCheckpoints.length }}</span>
          <el-button link type="danger" @click="removeCheckpoint(index)">删除</el-button>
        </div>
        <el-form label-width="90px" size="small">
          <el-form-item label="标题">
            <el-input v-model="cp.title" placeholder="如：劳保用品查询" />
          </el-form-item>
          <el-form-item label="业务背景">
            <el-input v-model="cp.background" type="textarea" :rows="2" />
          </el-form-item>
          <el-form-item v-for="dim in DIMS" :key="dim.key" :label="dim.label">
            <el-input v-model="cp.dims[dim.key]" type="textarea" :rows="2" :placeholder="`一行一条${dim.label}要求`" />
          </el-form-item>
          <el-form-item label="来源锚点">
            <el-input v-model="cp.anchors" type="textarea" :rows="2" placeholder="一行一个，如 spec.md:12-18" />
          </el-form-item>
        </el-form>
      </div>

      <el-button class="add-cp" :icon="Plus" @click="addCheckpoint">添加检查点</el-button>

      <template #footer>
        <el-button @click="editVisible = false">取消</el-button>
        <el-button type="primary" :loading="editSaving" @click="saveRubric">保存</el-button>
      </template>
    </el-dialog>

    <!-- 详情 -->
    <el-drawer v-model="detailVisible" size="60%" :title="detail?.task.title ?? '评测详情'">
      <div v-loading="detailLoading">
        <template v-if="detail">
          <el-descriptions :column="4" border size="small" class="summary">
            <el-descriptions-item label="状态">
              {{ statusMap[detail.task.status]?.text ?? detail.task.status }}
            </el-descriptions-item>
            <el-descriptions-item label="提供方">{{ providerLabel(detail.task) }}</el-descriptions-item>
            <el-descriptions-item label="要点数">{{ detail.task.checkpointCount }}</el-descriptions-item>
            <el-descriptions-item label="通过率">{{ partsText(detail.task.parts) }}</el-descriptions-item>
          </el-descriptions>

          <el-empty v-if="!detail.domains.length" description="还没有领域规划结果，请先执行「规划领域」" />

          <el-collapse v-else v-model="expandedDomains">
            <el-collapse-item
              v-for="domain in detail.domains"
              :key="domain.domainId"
              :name="domain.domainId"
            >
              <template #title>
                <span class="domain-title">
                  领域 {{ domain.letter }}：{{ domain.title }}
                  <el-tag size="small" type="info">{{ domain.checkpointCount }} 条</el-tag>
                  <el-tag v-if="domain.report" size="small" type="success">
                    已校验 {{ domain.report.items.filter((i) => i.verdict === 'pass').length }}/{{
                      domain.report.items.length
                    }}
                  </el-tag>
                  <el-tag
                    v-if="domain.review"
                    size="small"
                    :type="domain.review.verdict === 'PASS' ? 'success' : 'warning'"
                  >
                    自审 {{ domain.review.verdict }}
                  </el-tag>
                </span>
              </template>
              <p v-if="domain.description" class="domain-desc">{{ domain.description }}</p>

              <div v-if="domain.review" class="review-panel">
                <div class="review-head">
                  <span class="review-title">AI 自审意见</span>
                  <span class="hint">只出意见，不会自动改；采纳后请核对再保存</span>
                </div>
                <div v-if="domain.review.verdict === 'PASS'" class="review-pass">
                  未发现待修问题。
                </div>
                <div
                  v-for="finding in domain.review.findings"
                  :key="finding.id"
                  class="finding"
                  :class="{ ignored: ignoredFindings.has(findingKey(domain, finding)) }"
                >
                  <div class="finding-head">
                    <el-tag size="small" :type="severityType[finding.severity] ?? 'info'">{{ finding.severity }}</el-tag>
                    <span class="finding-cp">{{ finding.checkpointId || '新检查点' }}</span>
                    <span class="finding-type">{{ finding.type }}</span>
                  </div>
                  <div class="finding-issue">{{ finding.issue }}</div>
                  <div v-if="finding.suggestion" class="finding-suggest">建议：{{ finding.suggestion }}</div>
                  <div v-if="finding.evidence" class="finding-evidence">依据：{{ finding.evidence }}</div>
                  <div class="finding-actions">
                    <el-button
                      size="small"
                      type="primary"
                      plain
                      :disabled="!auth.hasPerm('eval:requirement:edit')"
                      @click="adoptFinding(domain, finding)"
                    >
                      采纳
                    </el-button>
                    <el-button size="small" @click="ignoreFinding(domain, finding)">忽略</el-button>
                  </div>
                </div>
              </div>

              <div v-if="domain.rubric && auth.hasPerm('eval:requirement:edit')" class="domain-actions">
                <el-button size="small" type="primary" plain @click="openEdit(domain)">编辑要点</el-button>
                <span class="hint">人工修改后原校验结果会自动失效，需要重新校验</span>
              </div>

              <el-table v-if="itemsOf(domain).length" :data="itemsOf(domain)" border size="small">
                <el-table-column prop="id" label="ID" width="70" />
                <el-table-column prop="title" label="检查点" min-width="160" show-overflow-tooltip />
                <el-table-column label="审查标准" min-width="260">
                  <template #default="{ row }">
                    <span class="criteria">{{ criteriaText(row) }}</span>
                  </template>
                </el-table-column>
                <el-table-column label="来源锚点" width="150">
                  <template #default="{ row }">{{ anchorsText(row.anchors) }}</template>
                </el-table-column>
                <el-table-column label="校验" width="180">
                  <template #default="{ row }">
                    <template v-if="verdictOf(domain, row.id)">
                      <el-tag
                        size="small"
                        :type="verdictOf(domain, row.id)!.verdict === 'pass' ? 'success' : 'danger'"
                      >
                        {{ verdictOf(domain, row.id)!.verdict }}
                      </el-tag>
                      <div class="note">{{ verdictOf(domain, row.id)!.note }}</div>
                    </template>
                    <span v-else class="muted">未校验</span>
                  </template>
                </el-table-column>
              </el-table>
              <el-empty v-else description="该领域还未生成评测要点" :image-size="60" />
            </el-collapse-item>
          </el-collapse>
        </template>
      </div>
    </el-drawer>
  </div>
</template>

<style scoped>
.busy-tip {
  margin-bottom: 12px;
}

.eval-page {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.file-row {
  display: flex;
  gap: 8px;
  width: 100%;
}

.file-row .el-input {
  flex: 1;
}

.field-tip {
  color: #909399;
  font-size: 12px;
  line-height: 1.6;
  margin-top: 2px;
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 16px;
}

.toolbar-left {
  display: flex;
  align-items: center;
  gap: 12px;
}

.page-title {
  font-size: 16px;
  font-weight: 600;
}

.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}

.summary {
  margin-bottom: 16px;
}

.domain-title {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-weight: 600;
}

.domain-desc {
  margin: 0 0 12px;
  color: #606266;
  font-size: 13px;
}

.criteria {
  white-space: pre-line;
  font-size: 12px;
  color: #606266;
}

.note {
  margin-top: 4px;
  font-size: 12px;
  color: #909399;
}

.muted {
  color: #c0c4cc;
  font-size: 12px;
}

.review-panel {
  border: 1px solid #faecd8;
  background: #fdf6ec;
  border-radius: 6px;
  padding: 10px 12px;
  margin-bottom: 12px;
}

.review-head {
  display: flex;
  align-items: baseline;
  gap: 10px;
  margin-bottom: 8px;
}

.review-title {
  font-weight: 600;
  font-size: 13px;
  color: #b88230;
}

.review-panel .hint {
  font-size: 12px;
  color: #909399;
}

.review-pass {
  font-size: 13px;
  color: #67c23a;
}

.finding {
  background: #fff;
  border: 1px solid #f3e2c7;
  border-radius: 4px;
  padding: 8px 10px;
  margin-bottom: 8px;
}

.finding.ignored {
  opacity: 0.45;
}

.finding-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 4px;
}

.finding-cp {
  font-weight: 600;
  font-size: 12px;
  color: #409eff;
}

.finding-type {
  font-size: 12px;
  color: #909399;
}

.finding-issue {
  font-size: 13px;
  color: #303133;
  line-height: 1.5;
}

.finding-suggest,
.finding-evidence {
  margin-top: 4px;
  font-size: 12px;
  color: #606266;
  line-height: 1.5;
}

.finding-actions {
  margin-top: 6px;
  display: flex;
  gap: 8px;
}

.domain-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 10px;
}

.domain-actions .hint {
  font-size: 12px;
  color: #909399;
}

.edit-form {
  margin-bottom: 8px;
}

.cp-card {
  border: 1px solid #ebeef5;
  border-radius: 6px;
  padding: 12px;
  margin-bottom: 12px;
  background: #fafafa;
}

.cp-head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 10px;
}

.cp-id {
  font-weight: 600;
  color: #409eff;
}

.cp-tip {
  flex: 1;
  font-size: 12px;
  color: #909399;
}

.add-cp {
  width: 100%;
  border-style: dashed;
}
</style>
