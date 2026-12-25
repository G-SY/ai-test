<script setup lang="ts">
import { computed } from 'vue'
import type { OperationLog } from '@/api/oplog'

const props = withDefaults(defineProps<{ logs: OperationLog[]; llmLabel?: string }>(), { llmLabel: '真实模型' })

const hasDetail = computed(() => props.logs.some((log) => !!log.detail))

function formatTime(value?: string) {
  if (!value) return '-'
  return value.replace('T', ' ').slice(0, 19)
}

function formatDuration(ms?: number | null) {
  if (ms === null || ms === undefined || ms <= 0) return '-'
  return ms >= 1000 ? (ms / 1000).toFixed(1) + 's' : ms + 'ms'
}

function providerLabel(value?: string) {
  if (!value) return '-'
  return value === 'LLM' ? props.llmLabel : value === 'MOCK' ? '演示数据' : value
}
</script>

<template>
  <div class="log-wrap">
    <el-table :data="logs" border stripe size="small" row-key="id" empty-text="暂无操作记录">
      <el-table-column v-if="hasDetail" type="expand" width="40">
        <template #default="{ row }">
          <pre v-if="row.detail" class="log-detail">{{ row.detail }}</pre>
          <span v-else class="log-muted">本次操作没有错误详情</span>
        </template>
      </el-table-column>
      <el-table-column label="时间" width="165">
        <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
      </el-table-column>
      <el-table-column prop="actionLabel" label="动作" width="120" />
      <el-table-column label="结果" width="80">
        <template #default="{ row }">
          <el-tag size="small" :type="row.status === 'SUCCESS' ? 'success' : 'danger'">
            {{ row.status === 'SUCCESS' ? '成功' : '失败' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="耗时" width="80">
        <template #default="{ row }">{{ formatDuration(row.durationMs) }}</template>
      </el-table-column>
      <el-table-column label="执行人" width="100">
        <template #default="{ row }">{{ row.operator || '-' }}</template>
      </el-table-column>
      <el-table-column label="提供方" width="90">
        <template #default="{ row }">{{ providerLabel(row.provider) }}</template>
      </el-table-column>
      <el-table-column label="说明" min-width="320">
        <template #default="{ row }">
          <span :class="row.status === 'FAILED' ? 'log-message-failed' : 'log-message'">{{ row.message || '-' }}</span>
        </template>
      </el-table-column>
    </el-table>
    <div v-if="hasDetail" class="log-tip">失败记录可点左侧箭头展开，查看完整错误信息（异常链 + 堆栈）</div>
  </div>
</template>

<style scoped>
.log-detail {
  margin: 0;
  padding: 12px;
  background: #fef0f0;
  border-radius: 4px;
  font-size: 12px;
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-word;
  max-height: 420px;
  overflow: auto;
  color: #7a2e2e;
}

.log-muted {
  font-size: 12px;
  color: #909399;
}

.log-message {
  font-size: 12px;
  color: #606266;
  line-height: 1.5;
  white-space: pre-wrap;
  word-break: break-word;
}

.log-message-failed {
  font-size: 12px;
  color: #d03050;
  line-height: 1.5;
  white-space: pre-wrap;
  word-break: break-word;
}

.log-tip {
  margin-top: 8px;
  font-size: 12px;
  color: #909399;
}
</style>
