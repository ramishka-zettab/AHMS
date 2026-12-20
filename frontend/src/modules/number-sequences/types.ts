/** How long the admin must stop typing before the server is asked for a preview (UI timing, not business data). */
export const PREVIEW_DELAY_MS = 300

export type ResetRule = 'NEVER' | 'YEARLY' | 'DAILY'

/** One document type as the admin screen sees it. `next` is what the next issued number would look like. */
export interface NumberSequenceInfo {
  docType: string
  name: string
  format: string
  reset: ResetRule
  lastValue: number
  next: string
}

export interface NumberPreview {
  next: string
}
