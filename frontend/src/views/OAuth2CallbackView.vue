<script setup lang="ts">
import { onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Loading } from '@element-plus/icons-vue'
import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

onMounted(async () => {
  const accessToken = typeof route.query.accessToken === 'string' ? route.query.accessToken : ''
  const refreshToken = typeof route.query.refreshToken === 'string' ? route.query.refreshToken : ''

  if (!accessToken || !refreshToken) {
    ElMessage.error('SSO 回调缺少凭证')
    await router.replace({ name: 'login' })
    return
  }

  auth.applySsoTokens({ accessToken, refreshToken })
  try {
    await auth.fetchMe()
    ElMessage.success('登录成功')
    await router.replace({ name: 'dashboard' })
  } catch {
    auth.clear()
    await router.replace({ name: 'login' })
  }
})
</script>

<template>
  <div class="callback-page">
    <el-card shadow="never" class="callback-card">
      <el-icon class="is-loading" :size="28"><Loading /></el-icon>
      <p>正在完成登录，请稍候...</p>
    </el-card>
  </div>
</template>

<style scoped>
.callback-page {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 100vh;
  background: #f5f7fa;
}

.callback-card {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 24px 32px;
}

.callback-card p {
  margin: 0;
  color: #475569;
}
</style>
