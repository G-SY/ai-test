import axios, { AxiosError, type AxiosRequestConfig, type InternalAxiosRequestConfig } from 'axios'
import { ElMessage } from 'element-plus'
import { clearAuthStorage, getAccessToken, getRefreshToken, saveTokens } from '@/utils/token'
import type { ApiResult, TokenResponse } from '@/types'

const http = axios.create({
  baseURL: '/api',
  timeout: 15000
})

http.interceptors.request.use((config) => {
  const token = getAccessToken()
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

let refreshPromise: Promise<string | null> | null = null

async function refreshAccessToken(): Promise<string | null> {
  const refreshToken = getRefreshToken()
  if (!refreshToken) {
    return null
  }
  try {
    const response = await axios.post<ApiResult<TokenResponse>>('/api/auth/refresh', { refreshToken })
    const data = response.data.data
    saveTokens(data.accessToken, data.refreshToken)
    return data.accessToken
  } catch {
    clearAuthStorage()
    return null
  }
}

http.interceptors.response.use(
  (response) => {
    const body = response.data as ApiResult<unknown>
    if (body && typeof body.code === 'number') {
      if (body.code === 0) {
        return body.data
      }
      ElMessage.error(body.message || '请求失败')
      return Promise.reject(new Error(body.message))
    }
    return response.data
  },
  async (error: AxiosError<ApiResult<unknown>>) => {
    const original = error.config as (InternalAxiosRequestConfig & { _retry?: boolean }) | undefined
    const status = error.response?.status
    const isAuthEndpoint = Boolean(
      original?.url?.includes('/auth/login') || original?.url?.includes('/auth/refresh')
    )

    if (status === 401 && original && !original._retry && !isAuthEndpoint) {
      original._retry = true
      refreshPromise ??= refreshAccessToken().finally(() => {
        refreshPromise = null
      })
      const newToken = await refreshPromise
      if (newToken) {
        original.headers.Authorization = `Bearer ${newToken}`
        return http(original)
      }
      if (location.pathname !== '/login') {
        location.assign('/login')
      }
      return Promise.reject(error)
    }

    if (status === 403) {
      ElMessage.error('无权限访问')
    } else if (status === 401) {
      ElMessage.error(error.response?.data?.message || '用户名或密码错误')
    } else if (status) {
      ElMessage.error(error.response?.data?.message || `后端服务异常（HTTP ${status}），请查看后端日志`)
    } else if (error.code === 'ECONNABORTED') {
      ElMessage.error('请求超时：后端可能仍在执行，请稍后刷新列表查看结果')
    } else {
      ElMessage.error('无法连接后端服务（可能已停止），请确认 8080 端口后端正在运行')
    }
    return Promise.reject(error)
  }
)

export function get<T>(url: string, params?: Record<string, unknown>, config?: AxiosRequestConfig): Promise<T> {
  return http.get(url, { params, ...config }) as unknown as Promise<T>
}

export function post<T>(url: string, data?: unknown, config?: AxiosRequestConfig): Promise<T> {
  return http.post(url, data, config) as unknown as Promise<T>
}

export function put<T>(url: string, data?: unknown): Promise<T> {
  return http.put(url, data) as unknown as Promise<T>
}

export function del<T>(url: string): Promise<T> {
  return http.delete(url) as unknown as Promise<T>
}

export default http
