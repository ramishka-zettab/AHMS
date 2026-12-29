export interface Medicine {
  id: number
  code: string
  nameEn: string
  nameSi: string | null
  nameTa: string | null
  nameSanskrit: string | null
  formCode: string
  rxOnly: boolean
  containsMetal: boolean
  visha: boolean
  externalOnly: boolean
  boughtUnit: string
  boughtFactor: number
  baseUnit: string
  dispensedUnit: string
  dispensedFactor: number
  costPrice: number
  salePrice: number
  reorderLevel: number | null
  active: boolean
  formLocked: boolean
  lockVersion: number
}

/** Numbers travel as text so that nothing is rounded on the way; an empty field is null. */
export interface MedicineInput {
  nameEn: string
  nameSi: string | null
  nameTa: string | null
  nameSanskrit: string | null
  formCode: string
  rxOnly: boolean | null
  containsMetal: boolean | null
  visha: boolean | null
  externalOnly: boolean | null
  boughtUnit: string
  boughtFactor: string | null
  baseUnit: string
  dispensedUnit: string
  dispensedFactor: string | null
  costPrice: string | null
  salePrice: string | null
  reorderLevel: string | null
  active: boolean
  lockVersion: number | null
}

export interface MedicinePage {
  items: Medicine[]
  page: number
  totalPages: number
}

export interface RejectedRow {
  row: number
  issues: { field: string; messageKey: string }[]
}

export interface ImportReport {
  rowsRead: number
  rowsOk: number
  imported: number
  unknownColumns: string[]
  missingColumns: string[]
  rejected: RejectedRow[]
}
