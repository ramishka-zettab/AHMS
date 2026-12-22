import { describe, expect, it } from 'vitest'
import entry from '../main.ts?raw'

// Vuetify draws checkboxes, dropdown arrows and clear buttons with the Material Design Icons font.
// Without the stylesheet they are invisible, and component tests cannot see that.
describe('icon font', () => {
  it('is bundled by the app entry point', () => {
    expect(entry).toContain("import '@mdi/font/css/materialdesignicons.css'")
  })
})
