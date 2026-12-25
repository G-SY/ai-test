import { del, get, post, put } from './request'
import type { CreateRolePayload, RoleInfo, UpdateRolePayload } from '@/types'

export function listRoles(): Promise<RoleInfo[]> {
  return get<RoleInfo[]>('/admin/roles')
}

export function createRole(payload: CreateRolePayload): Promise<RoleInfo> {
  return post<RoleInfo>('/admin/roles', payload)
}

export function updateRole(id: number, payload: UpdateRolePayload): Promise<RoleInfo> {
  return put<RoleInfo>(`/admin/roles/${id}`, payload)
}

export function deleteRole(id: number): Promise<void> {
  return del<void>(`/admin/roles/${id}`)
}

export function assignRolePermissions(id: number, permissionIds: number[]): Promise<RoleInfo> {
  return put<RoleInfo>(`/admin/roles/${id}/permissions`, { permissionIds })
}
