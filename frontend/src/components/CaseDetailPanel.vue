<script setup lang="ts">
import { computed } from 'vue'
import { ArrowLeft, ArrowRight } from '@element-plus/icons-vue'
import type { RequirementPoint, TestCaseItem } from '@/api/testcase'

const props = defineProps<{
  item: TestCaseItem
  point?: RequirementPoint | null
  module?: string
  index?: number
  total?: number
}>()

const emit = defineEmits<{ (e: 'prev'): void; (e: 'next'): void }>()

const priorityType = computed<'danger' | 'warning' | 'info'>(() => {
  const p = props.item.priority
  if (p === 'P0') return 'danger'
  if (p === 'P1') return 'warning'
  return 'info'
})

const canPrev = computed(() => typeof props.index === 'number' && props.index > 0)
const canNext = computed(
  () => typeof props.index === 'number' && typeof props.total === 'number' && props.index < props.total - 1
)
</script>

<template>
  <div class="case-detail-panel">
    <div class="cd-head">
      <div class="cd-title"># {{ item.title }}</div>
      <div v-if="total && total > 1" class="cd-nav">
        <span class="cd-pos">{{ (index ?? 0) + 1 }} / {{ total }}</span>
        <el-button size="small" :icon="ArrowLeft" :disabled="!canPrev" title="上一条" @click="emit('prev')" />
        <el-button size="small" :icon="ArrowRight" :disabled="!canNext" title="下一条" @click="emit('next')" />
      </div>
    </div>

    <div class="cd-tags">
      <el-tag size="small" :type="priorityType">{{ item.priority }}</el-tag>
      <el-tag size="small" type="info" effect="plain">{{ item.id }}</el-tag>
      <el-tag v-if="module" size="small" effect="plain">{{ module }}</el-tag>
      <el-tag v-if="item.pointId" size="small" effect="plain">{{ item.pointId }}</el-tag>
      <el-tag v-if="item.inferred" size="small" type="warning" effect="plain">模型推断</el-tag>
    </div>

    <div class="cd-section">
      <div class="cd-label">前置条件</div>
      <div class="cd-box gray">{{ item.precondition || '-' }}</div>
    </div>

    <div class="cd-section">
      <div class="cd-label">测试步骤（{{ (item.steps || []).length }} 步）</div>
      <ol class="cd-steps">
        <li v-for="(s, i) in item.steps || []" :key="i">
          <span class="step-no">{{ i + 1 }}</span>
          <span class="step-text">{{ s }}</span>
        </li>
      </ol>
    </div>

    <div class="cd-section">
      <div class="cd-label">预期结果</div>
      <div class="cd-box green">{{ item.expected }}</div>
    </div>

    <div v-if="point" class="cd-section">
      <div class="cd-label">对应需求点</div>
      <div class="cd-point-summary">{{ point.id }} · {{ point.summary }}</div>
      <div class="cd-point-quote">{{ point.sourceQuote }}</div>
    </div>
  </div>
</template>

<style scoped>
.case-detail-panel {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.cd-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}

.cd-title {
  font-size: 16px;
  font-weight: 600;
  color: #303133;
  line-height: 1.5;
  word-break: break-word;
}

.cd-nav {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}

.cd-pos {
  font-size: 12px;
  color: #909399;
  white-space: nowrap;
}

.cd-tags {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.cd-section {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.cd-label {
  font-size: 12px;
  font-weight: 600;
  color: #606266;
}

.cd-box {
  padding: 10px 12px;
  border-radius: 6px;
  font-size: 13px;
  line-height: 1.6;
  color: #303133;
  word-break: break-word;
}

.cd-box.gray {
  background: #f4f5f7;
}

.cd-box.green {
  background: #f0f9eb;
  border: 1px solid #e1f3d8;
  color: #3c7a1f;
}

.cd-steps {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.cd-steps li {
  display: flex;
  align-items: flex-start;
  gap: 8px;
}

.step-no {
  flex: 0 0 20px;
  width: 20px;
  height: 20px;
  border-radius: 50%;
  background: #ecf5ff;
  color: #409eff;
  font-size: 12px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  margin-top: 1px;
}

.step-text {
  font-size: 13px;
  line-height: 1.6;
  color: #303133;
  word-break: break-word;
}

.cd-point-summary {
  font-size: 12px;
  color: #303133;
  line-height: 1.6;
}

.cd-point-quote {
  font-size: 12px;
  color: #909399;
  line-height: 1.6;
  word-break: break-word;
  padding: 8px 10px;
  background: #fafafa;
  border-radius: 4px;
}
</style>
