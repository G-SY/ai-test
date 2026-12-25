import { del, get, post } from './request'
import type { OperationLog } from './oplog'
import type { ParsedDocument } from './eval'

export type AcceptanceStatus = 'CREATED' | 'POINTS_READY' | 'CASES_READY' | 'FAILED'

export interface AcceptanceTask {
  id: number
  title: string
  status: AcceptanceStatus
  provider: string
  changeFileName?: string
  changeLineCount: number
  moduleCount: number
  pointCount: number
  caseCount: number
  message?: string
  createdBy?: string
  createdAt: string
  updatedAt: string
}

export interface ModuleLegend {
  module: string
  abbr: string
}

export interface AcceptancePoint {
  id: string
  module: string
  summary: string
  sourceQuote: string
}

export interface AcceptanceCaseItem {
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

export interface AcceptanceTaskDetail {
  task: AcceptanceTask
  changeText?: string
  modules: ModuleLegend[]
  points: AcceptancePoint[]
  cases: AcceptanceCaseItem[]
  logs: OperationLog[]
}

export interface AcceptanceExport {
  fileName: string
  content: string
}

export interface CreateAcceptancePayload {
  title: string
  changeText: string
  changeFileName?: string
}

export function pageAcceptanceTasks(params: { page: number; size: number }) {
  return get<{ items: AcceptanceTask[]; total: number }>('/eval/acceptance', params)
}

export function getAcceptanceTask(id: number) {
  return get<AcceptanceTaskDetail>('/eval/acceptance/' + id)
}

export function createAcceptanceTask(payload: CreateAcceptancePayload, provider?: string) {
  return post<AcceptanceTask>('/eval/acceptance' + (provider ? '?provider=' + provider : ''), payload)
}

/** 上传变更说明文件并解析成纯文本（.md / .txt / .docx / .pdf），回填到正文输入框 */
export function parseAcceptanceFile(file: File) {
  const form = new FormData()
  form.append('file', file)
  return post<ParsedDocument>('/eval/acceptance/parse-file', form, { timeout: 60000 })
}

// 拆验收点 / 按模块生成验收用例都会调用真实模型，单次可能跑几分钟，不能用全局 15s 超时
export function planAcceptanceTask(id: number) {
  return post<AcceptanceTask>('/eval/acceptance/' + id + '/plan', undefined, { timeout: 900000 })
}

export function authorAcceptanceTask(id: number) {
  return post<AcceptanceTask>('/eval/acceptance/' + id + '/author', undefined, { timeout: 900000 })
}

export function exportAcceptanceTask(id: number) {
  return get<AcceptanceExport>('/eval/acceptance/' + id + '/export')
}

export function deleteAcceptanceTask(id: number) {
  return del<void>('/eval/acceptance/' + id)
}
