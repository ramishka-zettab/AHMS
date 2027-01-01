import type { RouteLocationNormalized, RouteLocationRaw } from 'vue-router'
import { useAuthStore } from './authStore'

declare module 'vue-router' {
  interface RouteMeta {
    /** Permission key (for example `patient.view`) the user needs to open this route. */
    permission?: string
    /** A second key the route also needs. */
    alsoNeeds?: string
    /** Open to people who are not signed in (the sign-in page). */
    public?: boolean
  }
}

/**
 * Keeps people out of screens they cannot use: to sign-in when nobody is signed in, to "No access" when the
 * route's `meta.permission` is not held. The server still checks every action; this is not the security boundary.
 * A session left over from a page reload is restored first.
 */
export async function permissionGuard(
  to: RouteLocationNormalized,
): Promise<true | RouteLocationRaw> {
  const auth = useAuthStore()
  if (to.meta.public) return true
  if (!auth.isSignedIn && !(await auth.restore(to.name === 'queue-display'))) {
    return { name: 'login', query: to.fullPath === '/' ? {} : { redirect: to.fullPath } }
  }
  const required = [to.meta.permission, to.meta.alsoNeeds]
  return required.every((key) => !key || auth.has(key)) ? true : { name: 'no-access' }
}
