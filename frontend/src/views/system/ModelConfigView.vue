<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Connection, Refresh } from '@element-plus/icons-vue'
import {
  listModelConfigs,
  testModelConfig,
  updateModelConfig,
  type ModelConfig,
  type ModelTestResult
} from '@/api/model'
import { useAuthStore } from '@/stores/auth'

interface ModelDraft {
  baseUrl: string
  modelName: string
  apiKey: string
  temperature: number
  thinkingEnabled: boolean
  enabled: boolean
}

const auth = useAuthStore()
const loading = ref(false)
const savingCode = ref<string | null>(null)
const testingCode = ref<string | null>(null)
const configs = ref<ModelConfig[]>([])
const drafts = reactive<Record<string, ModelDraft>>({})
const results = reactive<Record<string, ModelTestResult | undefined>>({})

onMounted(load)

async function load() {
  loading.value = true
  try {
    configs.value = await listModelConfigs()
    syncDrafts()
  } finally {
    loading.value = false
  }
}

function syncDrafts() {
  for (const config of configs.value) {
    drafts[config.featureCode] = {
      baseUrl: config.baseUrl ?? '',
      modelName: config.modelName ?? '',
      apiKey: '',
      temperature: config.temperature ?? 0.2,
      thinkingEnabled: config.thinkingEnabled ?? false,
      enabled: config.enabled
    }
    results[config.featureCode] = undefined
  }
}

async function save(config: ModelConfig) {
  const draft = drafts[config.featureCode]
  if (!draft) return
  if (!draft.baseUrl.trim() || !draft.modelName.trim()) {
    ElMessage.warning('请填写接口地址与模型')
    return
  }
  savingCode.value = config.featureCode
  try {
    await updateModelConfig(config.featureCode, {
      baseUrl: draft.baseUrl.trim(),
      modelName: draft.modelName.trim(),
      apiKey: draft.apiKey.trim() || undefined,
      temperature: draft.temperature,
      thinkingEnabled: draft.thinkingEnabled,
      enabled: draft.enabled
    })
    ElMessage.success('已保存，立即生效')
    await load()
  } catch {
    // 错误提示由请求拦截器统一处理
  } finally {
    savingCode.value = null
  }
}

async function testConnection(config: ModelConfig) {
  const draft = drafts[config.featureCode]
  if (!draft) return
  testingCode.value = config.featureCode
  results[config.featureCode] = undefined
  try {
    // 用输入框里的当前值测试（不必先保存）
    results[config.featureCode] = await testModelConfig(config.featureCode, {
      baseUrl: draft.baseUrl.trim() || undefined,
      modelName: draft.modelName.trim() || undefined,
      apiKey: draft.apiKey.trim() || undefined
    })
  } catch {
    results[config.featureCode] = { ok: false, message: '测试请求失败，请查看后端服务状态', latencyMs: 0 }
  } finally {
    testingCode.value = null
  }
}

function updatedText(config: ModelConfig) {
  if (!config.updatedAt) return '尚未保存过配置'
  const time = config.updatedAt.replace('T', ' ').slice(0, 19)
  return '最近修改：' + (config.updatedBy || 'system') + ' · ' + time
}
</script>

<template>
  <div class="model-page">
    <el-card shadow="never">
      <div class="toolbar">
        <div class="toolbar-left">
          <span class="page-title">模型配置</span>
          <el-tag size="small" type="info">按功能分别指定模型</el-tag>
        </div>
        <div class="toolbar-right">
          <el-button :icon="Refresh" @click="load">刷新</el-button>
        </div>
      </div>

      <el-alert
        type="info"
        :closable="false"
        show-icon
        title="每个功能可单独指定使用的模型（OpenAI 兼容协议）。保存后立即生效，无需重启后端。"
        description="以 DeepSeek 官方为例：接口地址填 https://api.deepseek.com，模型填 deepseek-flash（V4.1），再填入你的 API Key 并打开「启用」。API Key 只保存在本机数据库，页面仅回显后四位；若不填 Key 只改其它项，原有 Key 保持不变。"
        class="hint"
      />

      <div v-loading="loading" class="model-list">
        <el-card v-for="config in configs" :key="config.featureCode" shadow="never" class="model-card">
          <div class="card-head">
            <div class="card-title">
              <span class="feature-name">{{ config.featureName }}</span>
              <el-tag size="small" type="info" class="code-tag">{{ config.featureCode }}</el-tag>
              <el-tag size="small" :type="config.enabled && config.apiKeyConfigured ? 'success' : 'warning'">
                {{ config.enabled && config.apiKeyConfigured ? '已启用' : '未启用' }}
              </el-tag>
            </div>
            <span class="meta">{{ updatedText(config) }}</span>
          </div>
          <div class="card-desc">{{ config.description }}</div>

          <el-form label-width="110px" class="model-form">
            <el-form-item label="接口地址">
              <el-input
                v-model="drafts[config.featureCode].baseUrl"
                placeholder="https://api.deepseek.com"
                clearable
              />
              <div class="field-tip">OpenAI 兼容地址；填到域名即可，路径由系统按 /v1/chat/completions 拼接</div>
            </el-form-item>
            <el-form-item label="模型">
              <el-input
                v-model="drafts[config.featureCode].modelName"
                placeholder="deepseek-flash"
                clearable
              />
              <div class="field-tip">DeepSeek 官方可选：deepseek-flash（V4.1，推荐，支持 1M 上下文）、deepseek-v4-pro</div>
            </el-form-item>
            <el-form-item label="API Key">
              <el-input
                v-model="drafts[config.featureCode].apiKey"
                type="password"
                show-password
                autocomplete="new-password"
                :placeholder="config.apiKeyConfigured
                  ? '已保存 ' + (config.apiKeyMask || '') + '，留空保持不变'
                  : '填写 API Key，例如 sk-xxxxxxxx'"
              />
            </el-form-item>
            <el-form-item label="温度">
              <el-input-number
                v-model="drafts[config.featureCode].temperature"
                :min="0"
                :max="2"
                :step="0.1"
                :precision="1"
                controls-position="right"
              />
              <div class="field-tip">越低输出越稳定，评测类任务建议 0.1 ~ 0.3；开启「深度思考」时温度不生效</div>
            </el-form-item>
            <el-form-item label="深度思考">
              <el-switch v-model="drafts[config.featureCode].thinkingEnabled" />
              <span class="field-tip inline">
                关闭 = 请求带 thinking.type=disabled，直接作答、明显更快（推荐）；开启 = 跟随 DeepSeek V4.1 默认思考模式，更准但慢数倍
              </span>
            </el-form-item>
            <el-form-item label="启用">
              <el-switch v-model="drafts[config.featureCode].enabled" />
              <span class="field-tip inline">关闭时「规范需求评测」会退回演示数据；启用后新建任务默认走真实模型</span>
            </el-form-item>
          </el-form>

          <div class="card-actions">
            <el-button
              v-if="auth.hasPerm('system:model:edit')"
              type="primary"
              :loading="savingCode === config.featureCode"
              @click="save(config)"
            >
              保存
            </el-button>
            <el-button
              v-if="auth.hasPerm('system:model:edit')"
              :icon="Connection"
              :loading="testingCode === config.featureCode"
              @click="testConnection(config)"
            >
              测试连通
            </el-button>
          </div>

          <div
            v-if="results[config.featureCode]"
            class="test-result"
            :class="results[config.featureCode]?.ok ? 'ok' : 'fail'"
          >
            <div class="result-title">
              {{ results[config.featureCode]?.ok ? '✅ 连通成功' : '❌ 连通失败' }}
              <span class="latency">{{ results[config.featureCode]?.latencyMs }} ms</span>
            </div>
            <div class="result-body">{{ results[config.featureCode]?.message }}</div>
            <div v-if="results[config.featureCode]?.reply" class="result-reply">
              模型回复：{{ results[config.featureCode]?.reply }}
            </div>
          </div>
        </el-card>
      </div>
    </el-card>
  </div>
</template>

<style scoped>
.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 16px;
}

.toolbar-left {
  display: flex;
  align-items: center;
  gap: 8px;
}

.page-title {
  font-size: 16px;
  font-weight: 600;
}

.hint {
  margin-bottom: 16px;
}

.model-card + .model-card {
  margin-top: 16px;
}

.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.card-title {
  display: flex;
  align-items: center;
  gap: 8px;
}

.feature-name {
  font-size: 15px;
  font-weight: 600;
}

.meta {
  color: #909399;
  font-size: 12px;
}

.card-desc {
  color: #606266;
  font-size: 13px;
  margin: 8px 0 16px;
}

.model-form {
  max-width: 720px;
}

.field-tip {
  color: #909399;
  font-size: 12px;
  line-height: 1.6;
  margin-top: 2px;
}

.field-tip.inline {
  margin: 0 0 0 12px;
}

.card-actions {
  display: flex;
  gap: 8px;
  margin-top: 4px;
}

.test-result {
  margin-top: 16px;
  padding: 12px 14px;
  border-radius: 6px;
  font-size: 13px;
  line-height: 1.7;
}

.test-result.ok {
  background: #f0f9eb;
  border: 1px solid #e1f3d8;
  color: #529b2e;
}

.test-result.fail {
  background: #fef0f0;
  border: 1px solid #fde2e2;
  color: #c45656;
}

.result-title {
  font-weight: 600;
}

.latency {
  margin-left: 8px;
  font-weight: 400;
  opacity: 0.8;
}

.result-body {
  word-break: break-all;
  white-space: pre-wrap;
}

.result-reply {
  color: #606266;
}
</style>
