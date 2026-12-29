import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'
import type { Permission, Role, RoleDraft, StoreLevels, UserScope, UserScopePage } from './types'

const ROLES = '/api/v1/admin/roles'
const SCOPES = '/api/v1/admin/store-scope'

export function createRolesApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    async list(): Promise<Role[]> {
      return (await client.get<Role[]>(ROLES)).data
    },
    async permissions(): Promise<Permission[]> {
      return (await client.get<Permission[]>(`${ROLES}/permissions`)).data
    },
    async create(draft: RoleDraft): Promise<Role> {
      return (await client.post<Role>(ROLES, draft)).data
    },
    async update(id: number, draft: RoleDraft): Promise<Role> {
      return (await client.put<Role>(`${ROLES}/${id}`, draft)).data
    },
    async userScopes(page: number): Promise<UserScopePage> {
      return (await client.get<UserScopePage>(SCOPES, { params: { page } })).data
    },
    /** Changes only the stores named. */
    async saveUserScope(userId: number, stores: StoreLevels): Promise<UserScope> {
      return (await client.patch<UserScope>(`${SCOPES}/${userId}`, { stores })).data
    },
  }
}

export type RolesApi = ReturnType<typeof createRolesApi>
