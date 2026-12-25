# 架构与鉴权设计

## 1. 总体结构

```
浏览器 (Vue3 + Element Plus)
   │  Axios  /api/*   (Bearer Access Token)
   ▼
Spring Security FilterChain
   ├─ CorsFilter
   ├─ JwtAuthenticationFilter   ← 解析 Token，注入 SecurityContext
   ├─ OAuth2LoginFilter          ← 仅当配置了 SSO registration
   └─ ExceptionHandling          ← 401/403 结构化 JSON
   ▼
Controller  (@PreAuthorize 权限码校验)
   ▼
Service → JPA Repository → SQLite
```

前后端分离开发期由 Vite 代理 `/api`、`/oauth2`、`/login/oauth2` 到 `localhost:8080`，生产可由 Nginx 统一反向代理。

## 2. 数据模型

| 表 | 说明 |
| --- | --- |
| `sys_user` | 用户，含 `provider`（LOCAL/OIDC）与 `provider_id` |
| `sys_role` | 角色，内置 ADMIN/TESTER/VIEWER，`builtin` 标记内置角色 |
| `sys_user_role` | 用户-角色多对多 |
| `sys_permission` | 权限节点，`code` 唯一，`type` 为 DIR/MENU/BUTTON，含路由 `path`、前端组件 `component`、图标、排序、可见性 |
| `sys_role_permission` | 角色-权限多对多 |

- 本地用户：`provider=LOCAL`，存储 BCrypt 密码。
- SSO 用户：`provider=OIDC`，`provider_id = registrationId + ":" + sub`，无本地密码。
- 用户状态 `ACTIVE/DISABLED`，禁用后登录与已有 Token 均被拒绝（每次请求回查用户）。

## 3. 账号密码登录

```
POST /api/auth/login {username, password}
  → AuthenticationManager(DaoAuthenticationProvider + BCrypt)
  → 校验通过后更新 lastLoginAt
  → 签发 accessToken(sub=username, uid, roles, typ=access, jti, exp=30m)
       refreshToken(sub=username, typ=refresh, jti, exp=7d)
  → 返回 { accessToken, refreshToken, expiresIn, user }
```

前端将两个 Token 存入 `localStorage`，每个请求自动附带 `Authorization: Bearer <access>`。

## 4. Token 刷新与登出

- 刷新：`POST /api/auth/refresh {refreshToken}`，校验 `typ=refresh` 且未吊销 → **轮换**（旧 refresh 的 `jti` 立即加入吊销名单）→ 返回新 Token 对。
- 登出：`POST /api/auth/logout`，将当前 access/refresh 的 `jti` 加入吊销名单。
- 吊销名单为内存 `ConcurrentHashMap<jti, expireAt>`，按过期时间惰性清理；单实例部署够用，多实例请替换为 Redis。
- 前端 Axios 响应拦截器在收到 401 时自动尝试一次刷新，失败则清空本地状态并跳转登录页。

## 5. 企业 SSO（OAuth2/OIDC）

```
前端点击 SSO
  → GET /oauth2/authorization/{registrationId}
  → 重定向到 IdP 授权页
  → IdP 回调 /login/oauth2/code/{registrationId}
  → OAuth2LoginSuccessHandler:
       registrationId + sub → 查找/创建本地用户（默认 VIEWER）
       刷新昵称/邮箱/头像与 lastLoginAt
       签发平台自有 JWT（与账号密码登录完全一致）
       302 到 {frontend}/oauth2/callback?accessToken=..&refreshToken=..
  → 前端回调页写入本地状态并进入首页
```

设计要点：

- **平台自有 Token 统一**：无论本地登录还是 SSO，后续接口都只认平台 JWT，业务代码无需区分来源。
- **动态启用**：只有配置了 `ClientRegistrationRepository`（即填写了至少一个 registration）才注册 OAuth2 登录入口，未配置时应用正常启动。
- **多提供方**：`registration` 下每增加一项，`/api/auth/sso/providers` 即返回一项，前端自动渲染按钮。
- **失败处理**：IdP 认证失败统一重定向回 `/login?ssoError=...`。

## 6. RBAC（角色 + 权限码）

用户 → 角色（多对多）→ 权限节点（多对多，节点自关联成树）。`UserPrincipal#getAuthorities` 同时返回两类权限：

- 角色码：`ROLE_ADMIN` / `ROLE_TESTER` / `ROLE_VIEWER` / `ROLE_{自定义角色 code}`
- 权限码：`sys_permission.code`，如 `system:user`、`system:user:create`

接口统一用权限码鉴权，例如：

```java
@PostMapping("/users")
@PreAuthorize("hasAuthority('system:user:create')")
```

这样「自定义角色 + 勾选权限」即可直接生效，无需改代码。

### 权限节点类型

| 类型 | 含义 | 参与菜单 | 参与路由 |
| --- | --- | --- | --- |
| `DIR` | 目录/分组，仅作父节点 | 是（作为分组渲染） | 否 |
| `MENU` | 页面菜单 | 是 | 是（`path` + `component`） |
| `BUTTON` | 按钮/接口权限 | 否 | 否 |

### 默认分配

- 启动时 `DataInitializer` 幂等写入内置角色、权限树与管理员账号；
- `ADMIN` 拥有全部权限，`PermissionService.create` 新建节点后自动授予 ADMIN；
- `TESTER` / `VIEWER` 默认仅 `dashboard`。

### 安全约束

- 删除权限节点前检查是否有子节点；删除角色前检查是否有用户占用，并先清理角色-权限关联；
- 修改父级时 `ensureNoCycle` 防止树成环；
- 内置角色与 `ADMIN` 的权限分配被拒绝，避免把自己锁在门外。

## 7. 动态菜单与动态路由

```
登录成功 → auth.bootstrap(): GET /api/auth/me + GET /api/auth/menus（并行）
  → 菜单树仅含用户有权限的 DIR/MENU 节点，并自动补齐祖先目录
  → Pinia 保存 menus / permissions
  → router.registerDynamicRoutes(): 遍历 MENU 节点
       resolveView(node.component)  ← import.meta.glob('../views/**/*.vue') 按路径解析组件
       router.addRoute('layout', { path, name: node.code, component, meta: { title, icon, permission: code } })
  → 守卫校验 to.meta.permission，无权限跳 /403
退出登录 → resetDynamicRoutes() 移除已注册路由并重置 auth store
```

设计要点：

- **菜单即权限**：不额外维护一份菜单表，菜单树直接由权限节点派生，避免菜单与权限两张皮；
- **组件按路径懒加载**：`component` 填相对 `views/` 的路径（不含 `.vue`），新增页面无需改动路由文件；
- **首屏刷新安全**：动态路由注册后以 `return { path: to.fullPath, replace: true }` 重新解析一次目标路由，避免刷新后 404。
- **守卫判断顺序**：必须先判登录态，再判 `meta.public`。根路径 `/` 会重定向到 `/dashboard`，而该路由是动态注册的，首次进入时尚不存在，会落到 404 兜底路由；兜底路由带 `public`，若先放行 public 就会直接渲染 404 页而不是跳登录页。
- **无概览权限的兜底**：已登录但没有 `dashboard` 菜单时，跳到第一个可见菜单；一个菜单都没有则进 `/403`，不再显示 404。

## 8. 统一响应与错误码

```json
{ "code": 0, "message": "success", "data": {}, "timestamp": 1790000000000 }
```

| code | HTTP | 含义 |
| --- | --- | --- |
| 0 | 200 | 成功 |
| 40000 | 400 | 参数错误 |
| 40100 | 401 | 未登录/登录过期 |
| 40101 | 401 | 用户名或密码错误 |
| 40102 | 401 | Token 无效 |
| 40103 | 401 | Token 已过期 |
| 40104 | 401 | 账号已禁用 |
| 40300 | 403 | 无权限 |
| 40400 | 404 | 资源不存在 |
| 40900 | 409 | 资源冲突（如用户名重复） |
| 50000 | 500 | 服务器内部错误 |

## 9. 扩展点

- **新增业务模块**：在 `com.aitest.platform.<module>` 下按 `entity/repository/service/controller/dto` 分层；接口默认受保护，按权限码加 `@PreAuthorize`，并在「资源管理」中登记对应的 MENU/BUTTON 节点。
- **审计日志**：在 `JwtAuthenticationFilter` 或统一拦截器中记录 `uid + method + path + result`。
- **多实例**：Token 吊销名单换 Redis；数据库换 MySQL/PostgreSQL；会话保持无状态，可直接水平扩展。
- **表结构演进**：引入 Flyway，`ddl-auto=validate`，按版本管理迁移脚本。
