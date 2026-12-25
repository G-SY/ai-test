import { get, post } from './request'
import type { MenuNode, SsoProvider, TokenResponse, UserInfo } from '@/types'

export function login(payload: { username: string; password: string }): Promise<TokenResponse> {
  return post<TokenResponse>('/auth/login', payload)
}

export function refresh(refreshToken: string): Promise<TokenResponse> {
  return post<TokenResponse>('/auth/refresh', { refreshToken })
}

export function logout(refreshToken?: string | null): Promise<void> {
  return post<void>('/auth/logout', { refreshToken })
}

export function me(): Promise<UserInfo> {
  return get<UserInfo>('/auth/me')
}

export function ssoProviders(): Promise<SsoProvider[]> {
  return get<SsoProvider[]>('/auth/sso/providers')
}

export function menus(): Promise<MenuNode[]> {
  return get<MenuNode[]>('/auth/menus')
}
