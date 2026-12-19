import { createRouter, createWebHistory, type RouterHistory } from 'vue-router'
import { permissionGuard } from '../core/auth/permissionGuard'
import AuditLogPage from '../modules/audit/AuditLogPage.vue'
import ReferenceDataAdminPage from '../modules/reference-data/ReferenceDataAdminPage.vue'
import HomePage from './pages/HomePage.vue'
import NoAccessPage from './pages/NoAccessPage.vue'
import NotFoundPage from './pages/NotFoundPage.vue'

export function createAppRouter(history: RouterHistory = createWebHistory()) {
  const router = createRouter({
    history,
    routes: [
      { path: '/', name: 'home', component: HomePage },
      {
        path: '/admin/audit',
        name: 'audit',
        component: AuditLogPage,
        meta: { permission: 'audit.view' },
      },
      {
        path: '/admin/reference-data',
        name: 'reference-data-admin',
        component: ReferenceDataAdminPage,
        meta: { permission: 'settings.edit' },
      },
      { path: '/no-access', name: 'no-access', component: NoAccessPage },
      { path: '/:pathMatch(.*)*', name: 'not-found', component: NotFoundPage },
    ],
  })
  router.beforeEach(permissionGuard)
  return router
}
