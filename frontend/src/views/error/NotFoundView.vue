<script setup lang="ts">
import { useRouter } from 'vue-router'

const router = useRouter()
</script>

<template>
  <div class="error-page">
    <h1>404</h1>
    <p>页面不存在或已被移除。</p>
    <el-button type="primary" @click="router.replace('/dashboard')">返回概览</el-button>
  </div>
</template>

<style scoped>
.error-page {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  min-height: 100vh;
  gap: 12px;
}

.error-page h1 {
  margin: 0;
  font-size: 72px;
  color: #409eff;
}

.error-page p {
  margin: 0;
  color: #64748b;
}
</style>
