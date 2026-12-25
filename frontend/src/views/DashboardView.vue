<script setup lang="ts">
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()

const modules = [
  { title: '测试用例', desc: '用例设计与维护' },
  { title: '测试计划', desc: '计划编排与分配' },
  { title: '执行记录', desc: '执行结果与跟踪' },
  { title: '测试报告', desc: '质量度量与报告' }
]
</script>

<template>
  <div class="dashboard">
    <el-card shadow="never" class="welcome">
      <h2>欢迎回来，{{ auth.displayName }}</h2>
      <p>平台框架与鉴权已就绪，测试业务模块将在这里逐步建设。</p>
      <div class="tags">
        <el-tag type="success">JWT 鉴权</el-tag>
        <el-tag type="info">RBAC 角色</el-tag>
        <el-tag type="warning">当前角色：{{ auth.roles.join(' / ') || '无' }}</el-tag>
      </div>
    </el-card>

    <el-row :gutter="16" class="stats">
      <el-col v-for="item in modules" :key="item.title" :xs="24" :sm="12" :md="6">
        <el-card shadow="hover" class="module-card">
          <div class="module-title">{{ item.title }}</div>
          <div class="module-desc">{{ item.desc }}</div>
          <el-tag size="small" type="info">待建设</el-tag>
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<style scoped>
.welcome h2 {
  margin: 0 0 8px;
}

.welcome p {
  margin: 0 0 16px;
  color: #64748b;
}

.tags {
  display: flex;
  gap: 8px;
}

.stats {
  margin-top: 16px;
}

.module-card {
  margin-bottom: 16px;
}

.module-title {
  font-size: 16px;
  font-weight: 600;
}

.module-desc {
  margin: 8px 0 12px;
  color: #64748b;
  font-size: 13px;
}
</style>
