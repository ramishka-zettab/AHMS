import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'
import { createPriceListApi, type PriceItem } from '../price-list/api'

const CATALOGUE = '/api/v1/treatment/packages'
const SOLD = '/api/v1/treatment/entitlements'

export interface PackageInput {
  nameEn: string
  nameSi: string | null
  nameTa: string | null
  days: number
  sessions: number
  priceItemId: number
  active: boolean
}

export interface TreatmentPackage extends PackageInput {
  id: number
  /** Today's price from the price list; null before its first date. */
  price: number | null
  lockVersion: number
}

export const PACKAGE_STATES = ['ACTIVE', 'NEARLY_USED', 'USED_UP', 'EXPIRED', 'CANCELLED'] as const
export type PackageState = (typeof PACKAGE_STATES)[number]

/** A package sold to a patient, and what is left of it. */
export interface SoldPackage {
  id: number
  entitlementNo: string
  pid: string
  patientName: string
  packageNameEn: string
  packageNameSi: string | null
  packageNameTa: string | null
  sessionsTotal: number
  sessionsUsed: number
  validFrom: string
  validTo: string
  state: PackageState
  /** False when a non-paying patient was not charged. */
  charged: boolean
  cancellable: boolean
}

export interface SoldPackagePage {
  items: SoldPackage[]
  totalPages: number
}

/** What can be sold to one patient now. */
export interface SaleOffer {
  pid: string
  patientName: string
  visits: { visitId: number; visitNo: string; visitType: 'PAYING' | 'NON_PAYING' }[]
  packages: TreatmentPackage[]
  /** Null until an admin sets it; then nothing can be sold. */
  validityDays: number | null
}

export interface Sale {
  visitId: number
  packageId: number
  /** The same on every try of one sale, so that it is sold once. */
  requestKey: string
}

export function createPackageCatalogueApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    async list(): Promise<TreatmentPackage[]> {
      return (await client.get<TreatmentPackage[]>(CATALOGUE)).data
    },
    /** The items of the price list a package can be charged as. */
    async priceItems(): Promise<PriceItem[]> {
      return (await createPriceListApi(client).list()).filter((item) => item.category === 'PACKAGE')
    },
    async create(input: PackageInput): Promise<void> {
      await client.post(CATALOGUE, input)
    },
    async change(id: number, input: PackageInput, lockVersion: number): Promise<void> {
      await client.put(`${CATALOGUE}/${id}`, { ...input, lockVersion })
    },
  }
}

/** Patient numbers travel in the body, never in the URL. */
export function createSoldPackagesApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    async search(pid: string, state: PackageState | null, page: number): Promise<SoldPackagePage> {
      const body = { pid: pid || null, state, page }
      return (await client.post<SoldPackagePage>(`${SOLD}/search`, body)).data
    },
    async lookup(pid: string): Promise<SaleOffer> {
      return (await client.post<SaleOffer>(`${SOLD}/lookup`, { pid })).data
    },
    async sell(sale: Sale): Promise<SoldPackage> {
      return (await client.post<SoldPackage>(SOLD, sale)).data
    },
    async cancel(id: number, reason: string): Promise<void> {
      await client.post(`${SOLD}/${id}/cancel`, { reason })
    },
  }
}

export type PackageCatalogueApi = ReturnType<typeof createPackageCatalogueApi>
export type SoldPackagesApi = ReturnType<typeof createSoldPackagesApi>
