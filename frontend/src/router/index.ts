import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import type { MenuNode } from '@/types'

const viewModules = import.meta.glob('../views/**/*.vue')

function resolveView(component?: string) {
  if (!component) {
    return undefined
  }
  return viewModules[`../views/${component}.vue`]
}

let dynamicRouteNames: string[] = []

function firstMenuPath(nodes: MenuNode[]): string | null {
  for (const node of nodes) {
    if (node.type === 'MENU' && node.path) {
      return node.path
    }
    const child = firstMenuPath(node.children ?? [])
    if (child) {
      return child
    }
  }
  return null
}

function registerDynamicRoutes(menus: MenuNode[]): void {
  const walk = (nodes: MenuNode[]) => {
    for (const node of nodes) {
      if (node.type === 'MENU' && node.path && node.component && !router.hasRoute(node.code)) {
        const view = resolveView(node.component)
        if (view) {
          router.addRoute('layout', {
            path: node.path.replace(/^\//, ''),
            name: node.code,
            component: view,
            meta: { title: node.name, icon: node.icon, permission: node.code }
          })
          dynamicRouteNames.push(node.code)
        }
      }
      walk(node.children ?? [])
    }
  }
  walk(menus)
}

export function resetDynamicRoutes(): void {
  dynamicRouteNames.forEach((name) => {
    if (router.hasRoute(name)) {
      router.removeRoute(name)
    }
  })
  dynamicRouteNames = []
}

const routes: RouteRecordRaw[] = [
  {
    path: '/login',
    name: 'login',
    component: () => import('@/views/LoginView.vue'),
    meta: { public: true, title: '登录' }
  },
  {
    path: '/oauth2/callback',
    name: 'oauth2-callback',
    component: () => import('@/views/OAuth2CallbackView.vue'),
    meta: { public: true }
  },
  {
    path: '/',
    name: 'layout',
    component: () => import('@/layouts/BasicLayout.vue'),
    redirect: '/dashboard',
    children: [
      {
        path: 'eval/testcase/:id',
        name: 'testcase-detail',
        component: () => import('@/views/eval/TestCaseDetailView.vue'),
        meta: { title: '测试用例生成 · 任务详情', permission: 'eval:testcase' }
      },
      {
        path: 'eval/acceptance/:id',
        name: 'acceptance-detail',
        component: () => import('@/views/eval/AcceptanceDetailView.vue'),
        meta: { title: '变更验收用例 · 任务详情', permission: 'eval:acceptance' }
      },
      {
        path: 'eval/testrun/:id',
        name: 'testrun-detail',
        component: () => import('@/views/eval/TestRunDetailView.vue'),
        meta: { title: '用例执行 · 任务详情', permission: 'eval:testrun' }
      }
    ]
  },
  {
    path: '/403',
    name: 'forbidden',
    component: () => import('@/views/error/ForbiddenView.vue'),
    meta: { public: true }
  },
  {
    path: '/:pathMatch(.*)*',
    name: 'not-found',
    component: () => import('@/views/error/NotFoundView.vue'),
    meta: { public: true }
  }
]

const router = createRouter({
  history: createWebHistory(),
  routes
})

router.beforeEach(async (to) => {
  const auth = useAuthStore()

  // 登录后首次导航：拉取用户信息与菜单，注册动态路由后重新解析目标地址
  if (auth.isLoggedIn && !auth.routesLoaded) {
    try {
      await auth.bootstrap()
      registerDynamicRoutes(auth.menus)
    } catch {
      auth.clear()
      resetDynamicRoutes()
      return { name: 'login', query: { redirect: to.fullPath } }
    }

    if (to.path === '/dashboard' && !router.hasRoute('dashboard')) {
      const fallback = firstMenuPath(auth.menus)
      if (fallback && fallback !== to.path) {
        return { path: fallback, replace: true }
      }
    }
    return { path: to.fullPath, replace: true }
  }

  // 未登录：除登录/SSO 回调外一律去登录页。
  // 注意这一步必须排在 meta.public 判断之前 —— 根路径 / 会先重定向到 /dashboard，
  // 而 /dashboard 是动态路由、此时还没注册，会落到 404 兜底路由（它标了 public），
  // 若先放行 public 就会直接渲染 404 页，用户看到的就是"打开首页 404"。
  if (!auth.isLoggedIn) {
    const anonymousAllowed =
      to.name === 'login' || to.name === 'oauth2-callback' || to.name === 'forbidden'
    if (anonymousAllowed) {
      return true
    }
    return { name: 'login', query: { redirect: to.fullPath } }
  }

  if (to.name === 'login') {
    return { name: 'dashboard' }
  }

  // 已登录但没有任何菜单权限（或概览菜单未下发）：不要落到 404，
  // 有其他菜单就进第一个菜单，否则提示无权限。
  if (to.path === '/dashboard' && !router.hasRoute('dashboard')) {
    const fallback = firstMenuPath(auth.menus)
    if (fallback && fallback !== to.path) {
      return { path: fallback, replace: true }
    }
    return { name: 'forbidden' }
  }

  const requiredPermission = to.meta.permission as string | undefined
  if (requiredPermission && !auth.hasPerm(requiredPermission)) {
    return { name: 'forbidden' }
  }

  return true
})

export default router
