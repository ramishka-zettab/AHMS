import { defineStore } from 'pinia'

/**
 * Placeholder session. Login, token refresh and the real permission list arrive with AHMS-153;
 * until then nobody is signed in and no permission key is granted.
 */
export const useAuthStore = defineStore('auth', {
  state: () => ({
    accessToken: null as string | null,
    permissions: [] as string[],
  }),
  getters: {
    isSignedIn: (state) => state.accessToken !== null,
  },
  actions: {
    has(permissionKey: string): boolean {
      return this.permissions.includes(permissionKey)
    },
  },
})
