<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { Lock, User } from '@element-plus/icons-vue'
import { ssoProviders } from '@/api/auth'
import { useAuthStore } from '@/stores/auth'
import type { SsoProvider } from '@/types'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()

const formRef = ref<FormInstance>()
const loading = ref(false)
const providers = ref<SsoProvider[]>([])
const form = reactive({ username: '', password: '' })

const rules: FormRules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }]
}

onMounted(async () => {
  const ssoError = route.query.ssoError
  if (typeof ssoError === 'string' && ssoError) {
    ElMessage.error(ssoError)
  }
  try {
    providers.value = await ssoProviders()
  } catch {
    // SSO 未配置时忽略
  }
})

async function submit() {
  if (!formRef.value) {
    return
  }
  try {
    await formRef.value.validate()
  } catch {
    return
  }
  loading.value = true
  try {
    await auth.login({ username: form.username, password: form.password })
    ElMessage.success('登录成功')
    const redirect = typeof route.query.redirect === 'string' ? route.query.redirect : '/dashboard'
    await router.replace(redirect)
  } catch {
    // 错误提示由请求拦截器统一处理
  } finally {
    loading.value = false
  }
}

function goSso(provider: SsoProvider) {
  window.location.href = `/oauth2/authorization/${provider.registrationId}`
}
</script>

<template>
  <div class="login-page">
    <div class="login-panel">
      <div class="brand">
        <div class="brand-mark">AI</div>
        <div>
          <h1>AI Test Platform</h1>
          <p>测试平台 · 统一登录入口</p>
        </div>
      </div>

      <el-form ref="formRef" :model="form" :rules="rules" size="large" @keyup.enter="submit">
        <el-form-item prop="username">
          <el-input v-model="form.username" placeholder="用户名" :prefix-icon="User" autocomplete="username" />
        </el-form-item>
        <el-form-item prop="password">
          <el-input
            v-model="form.password"
            type="password"
            show-password
            placeholder="密码"
            :prefix-icon="Lock"
            autocomplete="current-password"
          />
        </el-form-item>
        <el-button type="primary" class="login-button" :loading="loading" @click="submit">登录</el-button>
      </el-form>

      <div v-if="providers.length" class="sso-area">
        <el-divider>或使用企业账号</el-divider>
        <el-button
          v-for="provider in providers"
          :key="provider.registrationId"
          class="sso-button"
          @click="goSso(provider)"
        >
          {{ provider.name }}
        </el-button>
      </div>

      <p class="hint">默认管理员：admin / Admin@123（首次登录后请修改）</p>
    </div>
  </div>
</template>

<style scoped>
.login-page {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 100vh;
  background: radial-gradient(circle at 20% 20%, #1e3a8a 0%, #0f172a 45%, #020617 100%);
}

.login-panel {
  width: 380px;
  padding: 36px 32px 24px;
  border-radius: 16px;
  background: #ffffff;
  box-shadow: 0 24px 60px rgba(2, 6, 23, 0.45);
}

.brand {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 28px;
}

.brand-mark {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 44px;
  height: 44px;
  border-radius: 12px;
  background: linear-gradient(135deg, #409eff, #6ee7b7);
  color: #0f172a;
  font-weight: 700;
}

.brand h1 {
  margin: 0;
  font-size: 20px;
}

.brand p {
  margin: 4px 0 0;
  font-size: 12px;
  color: #64748b;
}

.login-button {
  width: 100%;
  margin-top: 4px;
}

.sso-area {
  margin-top: 8px;
}

.sso-button {
  width: 100%;
  margin-bottom: 8px;
}

.hint {
  margin: 16px 0 0;
  font-size: 12px;
  color: #94a3b8;
  text-align: center;
}
</style>
