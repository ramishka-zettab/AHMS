export type UserStatus = 'ACTIVE' | 'INVITED' | 'LOCKED' | 'DISABLED'
export const STATUSES: UserStatus[] = ['ACTIVE', 'INVITED', 'LOCKED', 'DISABLED']

export interface UserRole {
  id: number
  code: string
  name: string
}

export interface User {
  id: number
  displayName: string
  username: string
  email: string | null
  status: UserStatus
  mfaEnabled: boolean
  lastSignInAt: string | null
  disabledReason: string | null
  roles: UserRole[]
}

export interface UserPage {
  items: User[]
  page: number
  totalPages: number
}

export interface UserSummary {
  active: number
  total: number
  disabled: number
  admins: number
  twoStepPercent: number
}

/** `restricted` roles manage roles, so only someone with `role.manage` may give them. */
export interface AssignableRole extends UserRole {
  restricted: boolean
}

export interface ResetLink {
  token: string
  expiresAt: string
}

export interface InvitedUser {
  user: User
  link: ResetLink
}

export interface UserFilter {
  role?: number
  status?: UserStatus
  page: number
}
