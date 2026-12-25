import { get, post, put } from './request'

export interface ModelConfig {
  featureCode: string
  featureName: string
  description: string
  baseUrl: string
  modelName: string
  /** API Key 掩码（如 sk-••••3f2a），明文不会返回 */
  apiKeyMask?: string
  apiKeyConfigured: boolean
  enabled: boolean
  temperature: number
  /** 是否开启模型深度思考（关闭后明显更快） */
  thinkingEnabled: boolean
  updatedBy?: string
  updatedAt?: string
}

export interface UpdateModelConfigPayload {
  baseUrl: string
  modelName: string
  /** 留空表示保持已保存的 Key 不变 */
  apiKey?: string
  temperature?: number
  thinkingEnabled?: boolean
  enabled?: boolean
}

export interface TestModelPayload {
  baseUrl?: string
  modelName?: string
  apiKey?: string
}

export interface ModelTestResult {
  ok: boolean
  message: string
  latencyMs: number
  reply?: string
}

export function listModelConfigs() {
  return get<ModelConfig[]>('/model-configs')
}

export function updateModelConfig(featureCode: string, payload: UpdateModelConfigPayload) {
  return put<ModelConfig>(`/model-configs/${featureCode}`, payload)
}

export function testModelConfig(featureCode: string, payload: TestModelPayload) {
  // 连通测试最长等 30s，给足超时（全局默认 15s）
  return post<ModelTestResult>(`/model-configs/${featureCode}/test`, payload, { timeout: 40000 })
}
