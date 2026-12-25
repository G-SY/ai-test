import { del, get, post, put } from './request'
import type {
  CreatePermissionPayload,
  PermissionNode,
  UpdatePermissionPayload
} from '@/types'

export function permissionTree(): Promise<PermissionNode[]> {
  return get<PermissionNode[]>('/admin/permissions/tree')
}

export function createPermission(payload: CreatePermissionPayload): Promise<PermissionNode> {
  return post<PermissionNode>('/admin/permissions', payload)
}

export function updatePermission(id: number, payload: UpdatePermissionPayload): Promise<PermissionNode> {
  return put<PermissionNode>(`/admin/permissions/${id}`, payload)
}

export function deletePermission(id: number): Promise<void> {
  return del<void>(`/admin/permissions/${id}`)
}
