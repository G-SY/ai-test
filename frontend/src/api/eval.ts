import { del, get, post, put } from './request'

export type EvalStatus = 'CREATED' | 'PLANNED' | 'RUBRIC_READY' | 'JUDGED' | 'FAILED'

export interface ParsedDocument {
  fileName: string
  text: string
  lineCount: number
  charCount: number
  format: string
}

export interface EvalTask {
  id: number
  title: string
  taskType: string
  status: EvalStatus
  provider: string
  prdFileName?: string
  prdLineCount: number
  domainCount: number
  checkpointCount: number
  passCount: number
  failCount: number
  priorityFailCount: number
  parts?: number
  message?: string
  createdBy?: string
  createdAt: string
  updatedAt: string
}

export interface Anchor {
  file: string
  start: number
  end: number
}

export interface Checkpoint {
  id: string
  title: string
  priorityCandidate?: boolean
  background: string
  criteria: {
    trigger: string[]
    precondition: string[]
    behavior: string[]
    constraint: string[]
    result: string[]
    permission: string[]
  }
  anchors: Anchor[]
}

export interface JudgeItem {
  itemId: string
  verdict: 'pass' | 'fail'
  evidence: Anchor[]
  note: string
}

export interface DomainRubric {
  domainId: string
  index: number
  letter: string
  title: string
  boundary: { covers: string[]; excludes: string[]; onlyEvaluates: string[] }
  groups: Array<{ groupId: string; name: string; boundary: string; checkpoints: Checkpoint[] }>
}

export interface ReviewFinding {
  id: string
  severity: 'P0' | 'P1' | 'P2' | 'P3'
  type: string
  checkpointId?: string
  issue: string
  evidence?: string
  suggestion?: string
  suggestedField?: 'title' | 'background' | 'trigger' | 'precondition' | 'behavior' | 'constraint' | 'result' | 'permission' | 'anchors' | 'new_checkpoint'
  suggestedText?: string
}

export interface RubricReview {
  domainId: string
  verdict: 'PASS' | 'REVISE'
  findings: ReviewFinding[]
}

export interface EvalDomain {
  domainId: string
  index: number
  letter: string
  title: string
  description?: string
  checkpointCount: number
  rubric?: DomainRubric
  review?: RubricReview
  report?: { domainId: string; items: JudgeItem[] }
}

export interface EvalTaskDetail {
  task: EvalTask
  prdText?: string
  domains: EvalDomain[]
}

export interface CreateTaskPayload {
  title: string
  prdText: string
  prdFileName?: string
}

export function pageEvalTasks(params: { page: number; size: number }) {
  return get<{ items: EvalTask[]; total: number }>('/eval/requirement', params)
}

export function getEvalTask(id: number) {
  return get<EvalTaskDetail>(`/eval/requirement/${id}`)
}

export function createEvalTask(payload: CreateTaskPayload, provider?: string) {
  return post<EvalTask>(`/eval/requirement${provider ? `?provider=${provider}` : ''}`, payload)
}

/** 上传 PRD / 候选文件并解析成纯文本（.md / .txt / .docx / .pdf），回填到输入框 */
export function parseEvalFile(file: File) {
  const form = new FormData()
  form.append('file', file)
  return post<ParsedDocument>('/eval/requirement/parse-file', form, { timeout: 60000 })
}

// 规划 / 生成 / 校验 / 自审都会调用真实模型，单次可能跑几分钟（领域多了更久），不能用全局 15s 超时
export function planEvalTask(id: number) {
  return post<EvalTask>('/eval/requirement/' + id + '/plan', undefined, { timeout: 900000 })
}

export function authorEvalTask(id: number) {
  return post<EvalTask>('/eval/requirement/' + id + '/author', undefined, { timeout: 900000 })
}

export function judgeEvalTask(id: number, payload: { candidateText: string; candidateFileName?: string }) {
  return post<EvalTask>('/eval/requirement/' + id + '/judge', payload, { timeout: 900000 })
}

export function reviewEvalTask(id: number) {
  return post<EvalTaskDetail>('/eval/requirement/' + id + '/review', undefined, { timeout: 900000 })
}

export function updateEvalRubric(id: number, domainId: string, rubric: DomainRubric) {
  return put<EvalTaskDetail>('/eval/requirement/' + id + '/domains/' + domainId, { rubric })
}

export function deleteEvalTask(id: number) {
  return del<void>('/eval/requirement/' + id)
}
