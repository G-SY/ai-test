import { del, get, post } from './request'
import type { OperationLog } from './oplog'
import type { ParsedDocument } from './eval'

export type CaseStatus = 'CREATED' | 'POINTS_READY' | 'CASES_STAGED' | 'CASES_READY' | 'FAILED'

export interface TestCaseTask {
  id: number
  title: string
  status: CaseStatus
  provider: string
  requirementFileName?: string
  requirementLineCount: number
  moduleCount: number
  pointCount: number
  /** 已确认入库的持久态用例数 */
  caseCount: number
  /** 暂存待确认的用例数（生成后未确认前只算这里） */
  stagedCaseCount: number
  message?: string
  createdBy?: string
  createdAt: string
  updatedAt: string
}

export interface ModuleLegend {
  module: string
  abbr: string
  /** 所属业务领域大块（旧任务可能没有） */
  domain?: string
}

export interface RequirementPoint {
  id: string
  module: string
  summary: string
  sourceQuote: string
}

export interface TestCaseItem {
  id: string
  pointId: string
  module?: string
  title: string
  priority: 'P0' | 'P1' | 'P2' | string
  precondition: string
  steps: string[]
  expected: string
  inferred?: boolean
}

export interface TopologyNode {
  module: string
  abbr: string
  summary: string
  pointCount: number
}

/** 依赖边：from 是前置/被依赖模块，to 依赖 from（测试执行建议先 from 后 to） */
export interface TopologyEdge {
  from: string
  to: string
  type: string
  reason: string
}

export interface ModuleTopology {
  nodes: TopologyNode[]
  edges: TopologyEdge[]
}

export interface TestCaseTaskDetail {
  task: TestCaseTask
  requirementText?: string
  modules: ModuleLegend[]
  points: RequirementPoint[]
  /** 已确认入库的持久态用例 */
  cases: TestCaseItem[]
  /** 暂存待确认的用例（生成后未确认前只放这里，页面优先展示它用于预览） */
  stagedCases?: TestCaseItem[]
  topology?: ModuleTopology
  logs: OperationLog[]
}

export interface TestCaseExport {
  fileName: string
  content: string
}

export interface CreateCaseTaskPayload {
  title: string
  requirementText: string
  requirementFileName?: string
}

export function pageCaseTasks(params: { page: number; size: number }) {
  return get<{ items: TestCaseTask[]; total: number }>('/eval/testcase', params)
}

export function getCaseTask(id: number) {
  return get<TestCaseTaskDetail>('/eval/testcase/' + id)
}

export function createCaseTask(payload: CreateCaseTaskPayload, provider?: string) {
  return post<TestCaseTask>('/eval/testcase' + (provider ? '?provider=' + provider : ''), payload)
}

/** 上传需求文件并解析成纯文本（.md / .txt / .docx / .pdf），回填到正文输入框 */
export function parseCaseFile(file: File) {
  const form = new FormData()
  form.append('file', file)
  return post<ParsedDocument>('/eval/testcase/parse-file', form, { timeout: 60000 })
}

// 拆需求点 / 按模块生成用例都会调用真实模型，单次可能跑几分钟，不能用全局 15s 超时
export function planCaseTask(id: number) {
  return post<TestCaseTask>('/eval/testcase/' + id + '/plan', undefined, { timeout: 900000 })
}

export function authorCaseTask(id: number) {
  return post<TestCaseTask>('/eval/testcase/' + id + '/author', undefined, { timeout: 900000 })
}

/** 确认入库：把暂存待确认的用例写入持久态（CASES_READY） */
export function confirmCaseTask(id: number) {
  return post<TestCaseTask>('/eval/testcase/' + id + '/confirm-cases')
}

/** 丢弃暂存用例（已入库的持久态用例保留） */
export function discardStagedCases(id: number) {
  return post<TestCaseTask>('/eval/testcase/' + id + '/discard-staged')
}

/** 重新分析模块职责摘要与模块间依赖关系（调用模型，多批并行需要几十秒） */
export function analyzeCaseTopology(id: number) {
  return post<ModuleTopology>('/eval/testcase/' + id + '/topology', undefined, { timeout: 600000 })
}

export function exportCaseTask(id: number) {
  return get<TestCaseExport>('/eval/testcase/' + id + '/export')
}

export function deleteCaseTask(id: number) {
  return del<void>('/eval/testcase/' + id)
}
