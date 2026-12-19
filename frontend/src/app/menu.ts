import type { RouteLocationRaw } from 'vue-router'

export interface MenuItem {
  to: RouteLocationRaw
  /** Locale key of the label. */
  labelKey: string
  /** Permission key needed to see the item; none means everyone. */
  permission?: string
}

/** The side menu. Each module adds its entries with its own permission key. */
export const MENU: readonly MenuItem[] = [
  { to: { name: 'home' }, labelKey: 'menu.home' },
  { to: { name: 'audit' }, labelKey: 'menu.audit', permission: 'audit.view' },
  {
    to: { name: 'reference-data-admin' },
    labelKey: 'menu.referenceData',
    permission: 'settings.edit',
  },
]
