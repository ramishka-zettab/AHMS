import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'
import type { ImportReport, Medicine, MedicineInput, MedicinePage } from './types'

const ITEMS = '/api/v1/pharmacy/items'
const OPENING_STOCK = '/api/v1/pharmacy/opening-stock'

function upload(file: File): FormData {
  const body = new FormData()
  body.append('file', file)
  return body
}

export function createMedicinesApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    async list(form: string | undefined, page: number): Promise<MedicinePage> {
      return (await client.get<MedicinePage>(ITEMS, { params: { form, page } })).data
    },
    async add(input: MedicineInput): Promise<Medicine> {
      return (await client.post<Medicine>(ITEMS, input)).data
    },
    async change(id: number, input: MedicineInput): Promise<Medicine> {
      return (await client.put<Medicine>(`${ITEMS}/${id}`, input)).data
    },
    async checkImport(file: File): Promise<ImportReport> {
      return (await client.post<ImportReport>(`${ITEMS}/import/check`, upload(file))).data
    },
    async importFile(file: File): Promise<ImportReport> {
      return (await client.post<ImportReport>(`${ITEMS}/import`, upload(file))).data
    },
    async checkStock(file: File): Promise<ImportReport> {
      return (await client.post<ImportReport>(`${OPENING_STOCK}/check`, upload(file))).data
    },
    async importStock(file: File): Promise<ImportReport> {
      return (await client.post<ImportReport>(`${OPENING_STOCK}/import`, upload(file))).data
    },
  }
}

export type MedicinesApi = ReturnType<typeof createMedicinesApi>
