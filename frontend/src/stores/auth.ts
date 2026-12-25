import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import * as authApi from '@/api/auth'
import {
  clearAuthStorage,
  getAccessToken,
  getRefreshToken,
  getStoredUser,
  saveTokens,
  saveUser
} from '@/utils/token'
import type { MenuNode, TokenResponse, UserInfo } from '@/types'

export const useAuthStore = defineStore('auth', () => {
  const accessToken = ref(getAccessToken())
  const refreshToken = ref(getRefreshToken())
  const user = ref<UserInfo | null>(getStoredUser<UserInfo>())
  const menus = ref<MenuNode[]>([])
  const routesLoaded = ref(false)

  const isLoggedIn = computed(() => Boolean(accessToken.value))
  const roles = computed(() => user.value?.roles ?? [])
  const permissions = computed(() => user.value?.permissions ?? [])
  const isAdmin = computed(() => roles.value.includes('ADMIN'))
  const displayName = computed(() => user.value?.nickname || user.value?.username || '')

  function hasPerm(code: string): boolean {
    return permissions.value.includes(code)
  }

  function applyTokens(tokenResponse: TokenResponse): void {
    accessToken.value = tokenResponse.accessToken
    refreshToken.value = tokenResponse.refreshToken
    user.value = tokenResponse.user
    saveTokens(tokenResponse.accessToken, tokenResponse.refreshToken)
    saveUser(tokenResponse.user)
  }

  async function login(payload: { username: string; password: string }): Promise<TokenResponse> {
    const data = await authApi.login(payload)
    applyTokens(data)
    return data
  }

  function applySsoTokens(tokens: { accessToken: string; refreshToken: string }): void {
    accessToken.value = tokens.accessToken
    refreshToken.value = tokens.refreshToken
    saveTokens(tokens.accessToken, tokens.refreshToken)
  }

  async function fetchMe(): Promise<UserInfo> {
    const info = await authApi.me()
    user.value = info
    saveUser(info)
    return info
  }

  /**
   * 登录后一次性拉取当前用户信息与可见菜单，供动态路由与权限判断使用。
   */
  async function bootstrap(): Promise<void> {
    const [info, menuTree] = await Promise.all([authApi.me(), authApi.menus()])
    user.value = info
    saveUser(info)
    menus.value = menuTree
    routesLoaded.value = true
  }

  async function logout(): Promise<void> {
    try {
      await authApi.logout(refreshToken.value)
    } catch {
      // 忽略登出接口异常，本地状态仍需清理
    }
    clear()
  }

  function clear(): void {
    accessToken.value = ''
    refreshToken.value = ''
    user.value = null
    menus.value = []
    routesLoaded.value = false
    clearAuthStorage()
  }

  return {
    accessToken,
    refreshToken,
    user,
    menus,
    routesLoaded,
    isLoggedIn,
    roles,
    permissions,
    isAdmin,
    displayName,
    hasPerm,
    login,
    applyTokens,
    applySsoTokens,
    fetchMe,
    bootstrap,
    logout,
    clear
  }
})
