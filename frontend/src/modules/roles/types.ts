export type GrantAccess = 'FULL' | 'LIMITED'
export type ScopeLevel = 'NONE' | 'VIEW' | 'FULL'
export const STORES = ['S1', 'S2'] as const
export const LEVELS: ScopeLevel[] = ['NONE', 'VIEW', 'FULL']
export type StoreLevels = Record<string, ScopeLevel>

export interface Role {
  id: number
  code: string
  name: string
  canSee: string | null
  cannotSee: string | null
  lockVersion: number
  grants: Record<string, GrantAccess>
  stores: StoreLevels
}

export interface Permission {
  key: string
  description: string
  area: string
  /** Whether a limited grant narrows anything; otherwise it may not be chosen. */
  limitable: boolean
}

export interface RoleDraft {
  name: string
  grants: Record<string, GrantAccess>
  stores: StoreLevels
  lockVersion: number
}

export interface UserScope {
  userId: number
  username: string
  displayName: string
  roles: string[]
  own: StoreLevels
  fromRoles: StoreLevels
}

export interface UserScopePage {
  items: UserScope[]
  page: number
  totalPages: number
}
