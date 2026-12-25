import { del, get, post, put } from './request'
import type { CreateUserPayload, PageResult, RoleInfo, UpdateUserPayload, UserInfo } from '@/types'

export function pageUsers(params: { page: number; size: number; keyword?: string }): Promise<PageResult<UserInfo>> {
  return get<PageResult<UserInfo>>('/admin/users', params)
}

export function createUser(payload: CreateUserPayload): Promise<UserInfo> {
  return post<UserInfo>('/admin/users', payload)
}

export function updateUser(id: number, payload: UpdateUserPayload): Promise<UserInfo> {
  return put<UserInfo>(`/admin/users/${id}`, payload)
}

export function resetUserPassword(id: number, password: string): Promise<void> {
  return put<void>(`/admin/users/${id}/password`, { password })
}

export function deleteUser(id: number): Promise<void> {
  return del<void>(`/admin/users/${id}`)
}

export function listRoles(): Promise<RoleInfo[]> {
  return get<RoleInfo[]>('/admin/roles')
}
