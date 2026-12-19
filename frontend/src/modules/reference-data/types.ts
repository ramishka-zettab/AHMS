import type { LocaleCode } from '../../core/i18n'

/** Display text of one item. Sinhala and Tamil are null until the hospital supplies them. */
export interface RefLabels {
  en: string
  si: string | null
  ta: string | null
}

export interface RefItem {
  code: string
  labels: RefLabels
  sortOrder: number
  active: boolean
}

export interface RefList {
  key: string
  name: string
  items: RefItem[]
}

export interface RefSnapshot {
  version: string
  lists: RefList[]
}

export interface RefItemInput {
  labels: RefLabels
  sortOrder: number | null
}

export type { LocaleCode }
