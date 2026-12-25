# AI Test Platform

测试平台项目骨架。已完成**框架搭建**、**鉴权体系**（本地账号密码 + 企业 SSO 双通道）与**菜单/按钮级权限管理**（可视化维护角色与资源），测试业务功能后续逐步补充。

## 技术栈

| 层 | 选型 |
| --- | --- |
| 后端 | Java 21 · Spring Boot 3.5.16 · Spring Security 6 · Spring Data JPA |
| AI | Spring AI 1.1.8（OpenAI 兼容网关）：规范需求评测两个 Agent |
| 数据库 | SQLite（默认，零配置；可平滑切换 MySQL/PostgreSQL） |
| 鉴权 | JWT（jjwt 0.12）+ RBAC，OAuth2/OIDC 企业 SSO |
| 文档 | springdoc-openapi（Swagger UI） |
| 前端 | Vue 3.5 · Vite 5 · TypeScript · Element Plus · Pinia · Vue Router · Axios |

## 目录结构

```
.
├── backend/                       # Spring Boot 服务
│   ├── data/                      # SQLite 数据文件（已 gitignore）
│   └── src/main/java/com/aitest/platform/
│       ├── agent/requirement/     # 规范需求评测 Agent（生成 / 校验 / 契约校验）
│       ├── auth/                  # 登录/刷新/登出/SSO 入口
│       ├── common/                # 统一响应、错误码、全局异常
│       ├── config/                # 安全配置、配置属性、数据初始化
│       ├── security/              # JWT、过滤器、UserDetails、SSO 处理器
│       └── user/                  # 用户/角色/权限实体、仓储、服务、管理接口
├── frontend/                      # Vue3 前端
│   └── src/
│       ├── api/                   # 请求封装与接口
│       ├── layouts/               # 主布局
│       ├── router/                # 路由与守卫
│       ├── stores/                # Pinia 状态
│       ├── views/                 # 登录/概览/用户·角色·资源管理/错误页
│       └── utils/                 # Token 存储
└── docs/architecture.md           # 鉴权与架构设计说明
```

## 快速开始

前置：JDK 21、Maven 3.9+、Node 18+。

### 1. 启动后端

```bash
cd backend
export JAVA_HOME=$(/usr/libexec/java_home -v 21)   # 本机默认 JDK 不是 21 时执行
mvn spring-boot:run
```

- 服务地址：http://localhost:8080
- Swagger UI：http://localhost:8080/swagger-ui.html
- 数据库文件：`backend/data/aitest.db`（首次启动自动建表并初始化角色/管理员）

### 2. 启动前端

```bash
cd frontend
npm install
npm run dev
```

访问 http://localhost:5174 ，使用默认管理员登录：

```
账号：admin
密码：Admin@123
```

> 首次登录后请尽快在「系统管理 → 用户管理」中重置密码。

## 已完成能力

- 账号密码登录，签发 Access Token（30 分钟）+ Refresh Token（7 天）
- Refresh Token 轮换：刷新后旧 Token 立即失效；登出吊销 Token
- RBAC：内置 `ADMIN` / `TESTER` / `VIEWER`，角色可自定义；权限节点分 `DIR` / `MENU` / `BUTTON` 三类
- 权限码同时约束**接口**（`@PreAuthorize("hasAuthority('system:user:create')")`）与**界面**（`v-if="auth.hasPerm(...)"`）
- 后端按登录用户权限下发菜单树（`GET /api/auth/menus`），前端 `router.addRoute` 动态注册路由，未授权菜单不出现、直接访问被拦截
- 统一响应体 `{ code, message, data, timestamp }`，401/403 返回结构化 JSON
- 全局异常处理、参数校验、CORS、Swagger
- 前端：登录页、路由守卫、Axios 自动携带 Token + 401 静默刷新、主布局；概览页、用户管理（增删改查/重置密码）、角色管理（含权限分配）、资源管理（权限树维护）
- 企业 SSO：配置后登录页自动出现 SSO 按钮，回调换取平台 JWT

## 规范需求评测 Agent

已落地两个 Agent 的骨架与契约（详见 [docs/agents/](docs/agents/README.md)）：

| Agent | 职责 | 输出 |
| --- | --- | --- |
| `RubricAuthorAgent` | 按业务领域把 PRD 拆成可判定的检查点（plan → author，多领域并行） | `DomainRubric` JSON |
| `RubricJudgeAgent` | 逐条判定候选需求是否覆盖检查点，给候选证据行号（超 60 条按需求组分片） | `JudgeReport` JSON |
| `RubricReviewAgent` | 审计检查点本身（漏项/无来源扩写/原子性/可判定性），**只出意见不改尺子** | `RubricReview` JSON |

关键设计：模型只产结构化数据，**覆盖完整性、证据有效性、计分全部由代码校验**（`RubricValidator`、`JudgeReportValidator`、`EvaluationScorer`）。

已接成可运行链路（菜单「质量评测 → 规范需求评测」）：建任务（PRD 可粘贴正文，也可直接上传 `.md` / `.txt` / `.docx` / `.pdf`，服务端解析成文本回填、可再改）→ 规划领域 → 生成要点 → **人工编辑要点** → 校验候选（同样支持上传文件）→ 通过率。人工修改与 AI 产出过同一套校验（锚点/编号/粒度），改完旧校验结果自动失效。模型连接信息在「系统管理 → 模型配置」页按功能维护（接口地址 / 模型 / API Key，存库、保存即生效，无需重启；当前功能项为「规范需求评测」）。未配置或未启用时新建任务走 `MOCK` 演示数据；启用后默认走真实模型。详见 [docs/agents/orchestration-and-api.md](docs/agents/orchestration-and-api.md)。

## 主要接口

| 方法 | 路径 | 说明 | 鉴权 |
| --- | --- | --- | --- |
| POST | `/api/auth/login` | 账号密码登录 | 公开 |
| POST | `/api/auth/refresh` | 刷新令牌（轮换） | 公开 |
| POST | `/api/auth/logout` | 登出并吊销令牌 | 已登录 |
| GET | `/api/auth/me` | 当前用户信息（含角色与权限码） | 已登录 |
| GET | `/api/auth/menus` | 当前用户可见菜单树 | 已登录 |
| GET | `/api/auth/sso/providers` | 可用的 SSO 提供方 | 公开 |
| GET | `/api/admin/users` | 用户分页查询 | `system:user` |
| POST | `/api/admin/users` | 新建用户 | `system:user:create` |
| PUT | `/api/admin/users/{id}` | 编辑用户 | `system:user:update` |
| PUT | `/api/admin/users/{id}/password` | 重置密码 | `system:user:reset` |
| DELETE | `/api/admin/users/{id}` | 删除用户 | `system:user:delete` |
| GET | `/api/admin/roles` | 角色列表 | `system:role` 或用户管理相关权限 |
| POST | `/api/admin/roles` | 新建角色 | `system:role:create` |
| PUT | `/api/admin/roles/{id}` | 编辑角色 | `system:role:update` |
| PUT | `/api/admin/roles/{id}/permissions` | 分配权限 | `system:role:assign` |
| DELETE | `/api/admin/roles/{id}` | 删除角色 | `system:role:delete` |
| GET | `/api/admin/permissions/tree` | 权限（资源）树 | `system:permission` |
| POST | `/api/admin/permissions` | 新建权限节点 | `system:permission:create` |
| PUT | `/api/admin/permissions/{id}` | 编辑权限节点 | `system:permission:update` |
| DELETE | `/api/admin/permissions/{id}` | 删除权限节点 | `system:permission:delete` |
| GET | `/api/model-configs` | 按功能列出模型配置（API Key 只回显掩码） | `system:model` |
| PUT | `/api/model-configs/{featureCode}` | 保存某功能的模型配置（Key 留空不改） | `system:model:edit` |
| POST | `/api/model-configs/{featureCode}/test` | 测试模型连通（用输入框当前值） | `system:model:edit` |
| GET | `/oauth2/authorization/{registrationId}` | 发起 SSO 登录 | 公开 |

## 权限模型（菜单 + 按钮）

权限节点存于 `sys_permission`，通过 `sys_role_permission` 与角色关联，用户的有效权限 = 其所有角色权限的并集。

| 类型 | 作用 | 示例 |
| --- | --- | --- |
| `DIR` | 仅作为菜单分组/父级容器，不生成路由 | `system` 系统管理 |
| `MENU` | 生成前端动态路由与侧边栏菜单 | `system:user` → `/system/users` |
| `BUTTON` | 仅作为接口/按钮鉴权码，不占菜单 | `system:user:create` |

默认资源与分配：

- 概览 `dashboard`、系统管理 `system`，以及用户/角色/资源管理三组菜单与按钮权限；
- `ADMIN` 自动拥有全部权限（新增权限节点也会自动授予 ADMIN）；
- `TESTER` / `VIEWER` 默认仅有 `dashboard`。

给自定义角色授权：进入「系统管理 → 角色管理」，点「分配权限」勾选菜单与按钮节点；保存后该角色用户重新登录（或刷新页面触发 `bootstrap`）即按新权限渲染菜单与按钮。

### 新增一个受权限控制的页面

1. 「资源管理」新建 `MENU` 节点：编码 `report:list`、路由 `/reports`、组件 `report/ReportView`；
2. 其下新建 `BUTTON` 节点，如 `report:export`；
3. 前端在 `frontend/src/views/report/ReportView.vue` 创建组件（名称需与「组件」字段一致，基于 `import.meta.glob` 自动解析）；
4. 后端接口加 `@PreAuthorize("hasAuthority('report:list')")`，前端按钮加 `v-if="auth.hasPerm('report:export')"`；
5. 给角色分配权限后刷新页面即可看到新菜单。

## 启用企业 SSO（OAuth2 / OIDC）

默认未启用。在 `backend/src/main/resources/application.yml` 中取消注释并按实际 IdP 填写：

```yaml
spring:
  security:
    oauth2:
      client:
        registration:
          oidc:
            client-id: ${SSO_CLIENT_ID}
            client-secret: ${SSO_CLIENT_SECRET}
            scope: openid,profile,email
            redirect-uri: "{baseUrl}/login/oauth2/code/{registrationId}"
            authorization-grant-type: authorization_code
            client-name: 企业统一登录
        provider:
          oidc:
            issuer-uri: ${SSO_ISSUER_URI}
```

重启后端后：

1. `/api/auth/sso/providers` 会返回已启用提供方，登录页自动渲染 SSO 按钮；
2. 用户在 IdP 完成认证后，后端按 `registrationId:sub` 查找/创建本地用户（默认 `VIEWER` 角色）；
3. 后端签发平台自有 JWT，重定向到前端 `/oauth2/callback`，前端落库并进入首页；
4. 需要新增提供方时，在 `registration` 下再加一项即可，前端自动出现多个按钮。

> IdP 侧回调地址需配置为 `http://<host>:8080/login/oauth2/code/{registrationId}`。

## 关键配置

| 配置项 | 默认值 | 说明 |
| --- | --- | --- |
| `app.jwt.secret` | 开发密钥 | **生产必须通过 `JWT_SECRET` 覆盖**（≥32 字节） |
| `app.jwt.access-token-ttl` | `30m` | Access Token 有效期 |
| `app.jwt.refresh-token-ttl` | `7d` | Refresh Token 有效期 |
| `app.cors.allowed-origins` | `http://localhost:5173`、`5174` | 允许的前端来源 |
| `app.frontend.base-url` | `http://localhost:5174` | SSO 回调跳转地址 |
| `app.seed.admin-*` | admin / Admin@123 | 首次启动初始化的管理员 |
| 模型接入（接口地址 / 模型 / API Key） | 未配置 | 不在配置文件里，改在页面「系统管理 → 模型配置」按功能维护（OpenAI 兼容协议，如 DeepSeek：`https://api.deepseek.com` + `deepseek-flash`），保存即生效 |
| `app.agent.rubric-*` | 2 次重试 / 4 并发 | 评测 Agent 的契约校验重试与并发度 |

## 切换数据库

当前 SQLite 适合本地起步。切换 MySQL/PostgreSQL 时：

1. 替换 `spring.datasource` 为对应驱动与连接串，移除 Hikari 单连接限制；
2. 将 `spring.jpa.database-platform` 改为对应方言（如 `org.hibernate.dialect.MySQLDialect`）；
3. 生产环境建议引入 Flyway 管理表结构，并将 `ddl-auto` 改为 `validate`。

## 后续规划

- 测试用例 / 测试计划 / 执行记录 / 测试报告模块
- CI（Jenkins/GitHub Actions）与自动化测试（pytest/Playwright）结果接入
- 操作审计日志、多实例 Token 吊销（Redis）
