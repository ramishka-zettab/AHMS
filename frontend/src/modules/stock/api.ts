import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'

const BASE = '/api/v1/pharmacy/stock'

export type MovementType =
  | 'RECEIPT'
  | 'TRANSFER_OUT'
  | 'TRANSFER_IN'
  | 'DISPENSE'
  | 'SALE'
  | 'PATIENT_RETURN'
  | 'SUPPLIER_RETURN'
  | 'WRITE_OFF'
  | 'COUNT_ADJUSTMENT'
  | 'PRODUCTION_CONSUME'
  | 'PRODUCTION_PRODUCE'
  | 'MAR_USE'
  | 'WARD_ISSUE'
  | 'WARD_RETURN'

export type LotState = 'QUARANTINE' | 'AVAILABLE' | 'BLOCKED' | 'REJECTED'
export type AlertStatus = 'EXPIRED' | 'EXPIRING'

export interface StockItem {
  itemId: number
  code: string
  nameEn: string
  nameSi: string | null
  nameTa: string | null
  baseUnit: string
  onHand: number
  usable: number
  /** The counter's level from the catalogue; null when it has none. */
  reorderLevel: number | null
  low: boolean
}

export interface LedgerEntry {
  id: number
  eventAt: string
  enteredAt: string
  type: MovementType
  qty: number
  balance: number
  lotNo: string
  expiryDate: string
  refType: string
  refId: string
  reversesId: number | null
  by: string
}

export interface Lot {
  lotId: number
  lotNo: string
  expiryDate: string
  state: LotState
  onHand: number
  expired: boolean
  expiring: boolean
}

export interface ItemLots {
  item: StockItem
  lots: Lot[]
}

export interface AlertLot {
  itemId: number
  code: string
  nameEn: string
  nameSi: string | null
  nameTa: string | null
  baseUnit: string
  lotId: number
  lotNo: string
  expiryDate: string
  state: LotState
  onHand: number
}

export interface StockAlerts {
  asOf: string
  warningDays: number | null
  expired: number
  expiring: number
  lowStock: number
}

export interface Page<T> {
  items: T[]
  page: number
  size: number
  totalItems: number
  totalPages: number
}

/** The pharmacy counter's stock. Read only: stock changes through documents, never from these screens. */
export function createStockApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    async items(q: string, page: number, lowOnly?: boolean): Promise<Page<StockItem>> {
      const params = { q, page, lowOnly }
      return (await client.get<Page<StockItem>>(`${BASE}/items`, { params })).data
    },
    async ledger(itemId: number, page: number): Promise<Page<LedgerEntry>> {
      const url = `${BASE}/items/${itemId}/ledger`
      return (await client.get<Page<LedgerEntry>>(url, { params: { page } })).data
    },
    async lots(itemId: number): Promise<ItemLots> {
      return (await client.get<ItemLots>(`${BASE}/items/${itemId}/lots`)).data
    },
    async alertLots(status: AlertStatus, page: number): Promise<Page<AlertLot>> {
      return (await client.get<Page<AlertLot>>(`${BASE}/lots`, { params: { status, page } })).data
    },
    async alerts(): Promise<StockAlerts> {
      return (await client.get<StockAlerts>(`${BASE}/alerts`)).data
    },
  }
}

export type StockApi = ReturnType<typeof createStockApi>
