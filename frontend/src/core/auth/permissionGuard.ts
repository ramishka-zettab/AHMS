import type { RouteLocationNormalized, RouteLocationRaw } from 'vue-router'
import { useAuthStore } from './authStore'

declare module 'vue-router' {
  interface RouteMeta {
    /** Permission key (for example `patient.view`) the user needs to open this route. */
    permission?: string
  }
}

/**
 * Stub guard: refuses a route whose `meta.permission` the user does not hold.
 * The server still checks every action; this only keeps people out of screens they cannot use.
 */
export function permissionGuard(to: RouteLocationNormalized): true | RouteLocationRaw {
  const required = to.meta.permission
  if (!required) return true
  return useAuthStore().has(required) ? true : { name: 'no-access' }
}
