import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'
import type {
  AssignableRole,
  InvitedUser,
  ResetLink,
  User,
  UserFilter,
  UserPage,
  UserSummary,
} from './types'

const USERS = '/api/v1/admin/users'

export function createUsersApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    async list(filter: UserFilter): Promise<UserPage> {
      return (await client.get<UserPage>(USERS, { params: filter })).data
    },
    async summary(): Promise<UserSummary> {
      return (await client.get<UserSummary>(`${USERS}/summary`)).data
    },
    async roles(): Promise<AssignableRole[]> {
      return (await client.get<AssignableRole[]>(`${USERS}/roles`)).data
    },
    async add(name: string, email: string, roleIds: number[]): Promise<InvitedUser> {
      return (await client.post<InvitedUser>(USERS, { name, email, roleIds })).data
    },
    async changeRoles(id: number, roleIds: number[], reason: string): Promise<User> {
      return (await client.put<User>(`${USERS}/${id}/roles`, { roleIds, reason })).data
    },
    async disable(id: number, reason: string): Promise<User> {
      return (await client.post<User>(`${USERS}/${id}/disable`, { reason })).data
    },
    async enable(id: number): Promise<InvitedUser> {
      return (await client.post<InvitedUser>(`${USERS}/${id}/enable`)).data
    },
    async resetPassword(id: number): Promise<ResetLink> {
      return (await client.post<ResetLink>(`${USERS}/${id}/password-reset`)).data
    },
  }
}

export type UsersApi = ReturnType<typeof createUsersApi>
