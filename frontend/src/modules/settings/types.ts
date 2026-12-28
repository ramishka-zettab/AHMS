/** One setting as the server sends it. Values are strings; a missing one is null (unset). */
export interface SettingView {
  key: string
  group: SettingGroup
  type: SettingType
  /** The value in force. */
  value: string | null
  unit: string | null
  min: string | number | null
  max: string | number | null
  choices: string[]
  labels: { en: string; si: string | null; ta: string | null }
  requiresClinicalApproval: boolean
  /** A clinical value waiting for a second person to approve it. */
  pendingValue: string | null
  pendingAt: string | null
  updatedAt: string | null
  lockVersion: number
}

export interface ClinicalSettingView extends SettingView {
  /** True when the signed-in user proposed the waiting value, so cannot decide it. */
  pendingByMe: boolean
}

export type SettingType =
  'TEXT' | 'EMAIL' | 'INTEGER' | 'DECIMAL' | 'CHOICE' | 'TIME_LIST' | 'DOCUMENT'

export type SettingGroup = 'HOSPITAL' | 'MONEY' | 'SECURITY' | 'WARD' | 'LIMITS' | 'OFFLINE'

export interface SettingChange {
  key: string
  value: string
  lockVersion: number
}

export interface SettingHistoryEntry {
  action: 'CHANGED' | 'PROPOSED' | 'APPROVED' | 'REJECTED'
  oldValue: string | null
  newValue: string | null
  changedBy: string | number
  changedAt: string
}

/** Screen order of the groups. */
export const SETTING_GROUPS: readonly SettingGroup[] = [
  'HOSPITAL',
  'MONEY',
  'SECURITY',
  'WARD',
  'LIMITS',
  'OFFLINE',
]

/** The setting whose value is the unit of every money setting. */
export const CURRENCY_KEY = 'money.currency'
