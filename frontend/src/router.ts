import { createRouter, createWebHistory } from 'vue-router'
import type { useAuthStore } from './stores/useAuthStore'

export function makeRouter(auth: ReturnType<typeof useAuthStore>) {
  const router = createRouter({
    history: createWebHistory(),
    routes: [
      { path: '/login', name: 'login', component: () => import('./views/login/LoginView.vue') },
      {
        path: '/', component: () => import('./layouts/IntelShell.vue'), meta: { private: true },
        children: [
          { path: '', redirect: () => auth.defaultPath },
          { path: 'radar', name: 'radar', component: () => import('./views/radar/RadarDashboardView.vue'), meta: { permissions: ['radar:workbench:view', 'analytics:risk:view'] } },
          { path: 'graph', name: 'graph', component: () => import('./views/graph/GraphExplorerView.vue'), meta: { permissions: ['menu:graph:explorer'] } },
          { path: 'alerts', name: 'alerts', component: () => import('./views/DomainView.vue'), props: { domain: 'alerts' }, meta: { permissions: ['menu:alerts-cases'] } },
          { path: 'cases', name: 'cases', component: () => import('./views/DomainView.vue'), props: { domain: 'cases' }, meta: { permissions: ['cases:view'] } },
          { path: 'rules', name: 'rules', component: () => import('./views/DomainView.vue'), props: { domain: 'rules' }, meta: { permissions: ['menu:rules'] } },
          { path: 'rules/:section', component: () => import('./views/DomainView.vue'), props: { domain: 'rules' }, meta: { permissions: ['menu:rules'] } },
          { path: 'ops', name: 'ops', component: () => import('./views/DomainView.vue'), props: { domain: 'ops' }, meta: { permissions: ['menu:ops'] } },
          { path: 'ops/:section', component: () => import('./views/DomainView.vue'), props: { domain: 'ops' }, meta: { permissions: ['menu:ops'] } },
          { path: 'access', component: () => import('./views/DomainView.vue'), props: { domain: 'access' } },
        ],
      },
      { path: '/:catchAll(.*)*', redirect: '/' },
    ],
  })
  router.beforeEach(async to => {
    await auth.restore()
    if (to.meta.private && !auth.user) return '/login'
    if (to.name === 'login' && auth.user) return auth.defaultPath
    const permissions = to.meta.permissions as string[] | undefined
    if (permissions?.length && !permissions.some(auth.can)) return auth.defaultPath === to.path ? '/access' : auth.defaultPath
  })
  return router
}
