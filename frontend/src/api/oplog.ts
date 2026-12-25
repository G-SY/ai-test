/** 任务操作记录（详情页展示；三个模块共用同一结构） */
export interface OperationLog {
  id: number
  taskType: string
  taskId: number
  action: string
  actionLabel: string
  status: 'SUCCESS' | 'FAILED' | string
  provider?: string
  operator?: string
  durationMs?: number | null
  message?: string
  detail?: string
  createdAt: string
}
