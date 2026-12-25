import { del, get, post } from './request'
import type { OperationLog } from './oplog'
import type { ParsedDocument } from './eval'

export type RunStatus = 'CREATED' | 'REPORT_READY' | 'FAILED'

export interface RunTask {
  id: number
  title: string
  status: RunStatus
  provider: string
  targetUrl: string
  casesFileName?: string
  caseCount: number
  passCount: number
  failCount: number
  blockedCount: number
  passRate: string
  message?: string
  createdBy?: string
  createdAt: string
  updatedAt: string
}

export interface RunCase {
  id: string
  title: string
  priority: string
  precondition: string
  steps: string[]
  expected: string
}

export interface RunResult {
  id: string
  title: string
  priority: string
  conclusion: '通过' | '失败' | '阻塞' | string
  actual: string
  evidence?: string
  screenshotPath?: string
}

export interface RunTaskDetail {
  task: RunTask
  cases: RunCase[]
  results: RunResult[]
  assetsPath?: string
  allowIrreversible: boolean
  reportMarkdown?: string
  logs: OperationLog[]
}

export interface CreateRunPayload {
  title: string
  targetUrl: string
  casesMarkdown: string
  casesFileName?: string
  assetsPath?: string
  loginAccount?: string
  loginPassword?: string
  allowIrreversible?: boolean
}

export interface RunReport {
  fileName: string
  content: string
}

export function pageRunTasks(params: { page: number; size: number }) {
  return get<{ items: RunTask[]; total: number }>('/eval/testrun', params)
}

export function getRunTask(id: number) {
  return get<RunTaskDetail>('/eval/testrun/' + id)
}

export function createRunTask(payload: CreateRunPayload, provider?: string) {
  return post<RunTask>('/eval/testrun' + (provider ? '?provider=' + provider : ''), payload)
}

/** 上传 cases.md 解析成纯文本，回填到输入框 */
export function parseCasesFile(file: File) {
  const form = new FormData()
  form.append('file', file)
  return post<ParsedDocument>('/eval/testrun/parse-file', form, { timeout: 60000 })
}

// 逐条执行用例：浏览器操作 + 模型判定，可能跑几分钟，不能用全局 15s 超时
export function runTestTask(id: number) {
  return post<RunTask>('/eval/testrun/' + id + '/run', undefined, { timeout: 1800000 })
}

export function exportRunReport(id: number) {
  return get<RunReport>('/eval/testrun/' + id + '/export')
}

export function deleteRunTask(id: number) {
  return del<void>('/eval/testrun/' + id)
}
