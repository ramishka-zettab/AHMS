import { vi } from 'vitest'
import { ApiRequestError, UNKNOWN_ERROR } from '../../core/http/apiError'
import type { SettingsApi } from './api'
import type { SettingView } from './types'

/** Invented settings for the screen tests; not the real defaults. */
export function setting(overrides: Partial<SettingView> & { key: string }): SettingView {
  return {
    group: 'MONEY',
    type: 'TEXT',
    value: null,
    unit: null,
    min: null,
    max: null,
    choices: [],
    labels: { en: overrides.key, si: null, ta: null },
    requiresClinicalApproval: false,
    pendingValue: null,
    pendingAt: null,
    updatedAt: null,
    lockVersion: 0,
    ...overrides,
  }
}

export const apiError = (
  status: number,
  fieldErrors: { field: string; messageKey: string }[] = [],
) => new ApiRequestError(status, { ...UNKNOWN_ERROR, fieldErrors })

export function fakeSettingsApi(overrides: Partial<Record<keyof SettingsApi, unknown>> = {}) {
  return {
    list: vi.fn().mockResolvedValue([]),
    save: vi.fn().mockResolvedValue([]),
    history: vi.fn().mockResolvedValue([]),
    listClinical: vi.fn().mockResolvedValue([]),
    approve: vi.fn().mockResolvedValue({}),
    reject: vi.fn().mockResolvedValue({}),
    ...overrides,
  } as unknown as SettingsApi & Record<keyof SettingsApi, ReturnType<typeof vi.fn>>
}
