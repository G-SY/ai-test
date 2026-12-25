export interface ApiResult<T> {
  code: number
  message: string
  data: T
  timestamp: number
}

export type UserStatus = 'ACTIVE' | 'DISABLED'
export type AuthProvider = 'LOCAL' | 'OIDC'
export type PermissionType = 'DIR' | 'MENU' | 'BUTTON'

export interface UserInfo {
  id: number
  username: string
  nickname?: string
  email?: string
  avatar?: string
  status: UserStatus
  provider: AuthProvider
  roles: string[]
  permissions: string[]
  lastLoginAt?: string
  createdAt?: string
}

export interface TokenResponse {
  accessToken: string
  refreshToken: string
  tokenType: string
  expiresIn: number
  user: UserInfo
}

export interface SsoProvider {
  registrationId: string
  name: string
}

export interface RoleInfo {
  id: number
  code: string
  name: string
  description?: string
  builtin: boolean
  permissionIds: number[]
}

export interface PermissionNode {
  id: number
  parentId?: number
  code: string
  name: string
  type: PermissionType
  path?: string
  component?: string
  icon?: string
  sortNo: number
  visible: boolean
  children: PermissionNode[]
}

export type MenuNode = PermissionNode

export interface PageResult<T> {
  items: T[]
  total: number
  page: number
  size: number
  totalPages: number
}

export interface CreateUserPayload {
  username: string
  password: string
  nickname?: string
  email?: string
  roleCodes: string[]
  status?: UserStatus
}

export interface UpdateUserPayload {
  nickname?: string
  email?: string
  roleCodes?: string[]
  status?: UserStatus
}

export interface CreateRolePayload {
  code: string
  name: string
  description?: string
  permissionIds?: number[]
}

export interface UpdateRolePayload {
  name: string
  description?: string
}

export interface CreatePermissionPayload {
  parentId?: number | null
  code: string
  name: string
  type: PermissionType
  path?: string
  component?: string
  icon?: string
  sortNo?: number
  visible?: boolean
}

export interface UpdatePermissionPayload {
  parentId?: number | null
  name: string
  path?: string
  component?: string
  icon?: string
  sortNo?: number
  visible?: boolean
}
