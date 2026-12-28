import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'
import type { ClinicalSettingView, SettingChange, SettingHistoryEntry, SettingView } from './types'

const ADMIN_BASE = '/api/v1/admin/settings'
const CLINICAL_BASE = '/api/v1/clinical-settings'

export function createSettingsApi(client: AxiosInstance = createAppHttpClient()) {
  const decide = async (key: string, decision: 'approve' | 'reject', lockVersion: number) =>
    (
      await client.post<SettingView>(`${CLINICAL_BASE}/${encodeURIComponent(key)}/${decision}`, {
        lockVersion,
      })
    ).data
  return {
    async list(): Promise<SettingView[]> {
      return (await client.get<SettingView[]>(ADMIN_BASE)).data
    },
    /** All or nothing. Returns every setting. Values go in the body, never in the URL. */
    async save(changes: SettingChange[]): Promise<SettingView[]> {
      return (await client.put<SettingView[]>(ADMIN_BASE, { changes })).data
    },
    async history(key: string): Promise<SettingHistoryEntry[]> {
      const url = `${ADMIN_BASE}/${encodeURIComponent(key)}/history`
      return (await client.get<SettingHistoryEntry[]>(url)).data
    },
    async listClinical(): Promise<ClinicalSettingView[]> {
      return (await client.get<ClinicalSettingView[]>(CLINICAL_BASE)).data
    },
    approve: (key: string, lockVersion: number) => decide(key, 'approve', lockVersion),
    reject: (key: string, lockVersion: number) => decide(key, 'reject', lockVersion),
  }
}

export type SettingsApi = ReturnType<typeof createSettingsApi>
