import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'
import { createPriceListApi, type PriceItem } from '../price-list/api'

const BASE = '/api/v1/treatment/therapies'

export interface TherapyInput {
  nameEn: string
  nameSi: string | null
  nameTa: string | null
  durationMinutes: number
  roomType: string
  staffCount: number
  priceItemId: number
  defaultOil: string | null
  defaultTemperatureC: number | null
  /** The blood pressure window applies before its sessions (AHMS-69). */
  usesHeat: boolean
  active: boolean
}

export interface Therapy extends TherapyInput {
  id: number
  /** Today's price from the price list; null before its first date. */
  price: number | null
  lockVersion: number
}

export function createTherapiesApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    async list(): Promise<Therapy[]> {
      return (await client.get<Therapy[]>(BASE)).data
    },
    /** The items of the price list a therapy can be charged as. */
    async priceItems(): Promise<PriceItem[]> {
      return (await createPriceListApi(client).list()).filter((item) => item.category === 'THERAPY')
    },
    async create(therapy: TherapyInput): Promise<void> {
      await client.post(BASE, therapy)
    },
    async change(id: number, therapy: TherapyInput, lockVersion: number): Promise<void> {
      await client.put(`${BASE}/${id}`, { ...therapy, lockVersion })
    },
  }
}

export type TherapiesApi = ReturnType<typeof createTherapiesApi>
