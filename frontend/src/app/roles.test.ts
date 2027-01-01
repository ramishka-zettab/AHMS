import { flushPromises } from '@vue/test-utils'
import { beforeEach, describe, expect, it } from 'vitest'
import { messages } from '../core/i18n'
import { defaultRoleGrants } from '../test/roleGrants'
import { menuLabels, mountApp, testUser } from '../test/mountApp'
import { MENU, type MenuItem } from './menu'

const opens = (item: MenuItem, permissions: string[]) =>
  [item.permission, item.alsoNeeds].every((key) => !key || permissions.includes(key))

const m = messages.en.menu

/** What each seeded role should see: the permission keys come from the backend seed, the menu is written by hand. */
const EXPECTED_MENU: Record<string, string[]> = {
  ADMIN: [
    m.home,
    m.patients,
    m.duplicates,
    m.packages,
    m.store1,
    m.store2,
    m.reports,
    m.sync,
    m.clashes,
    m.users,
    m.doctors,
    m.therapists,
    m.roles,
    m.audit,
    m.settings,
    m.priceList,
    m.therapies,
    m.wardSetup,
    m.therapyRooms,
    m.packageCatalogue,
    m.referenceData,
    m.numberSequences,
    m.thisComputer,
  ],
  RECEPTION: [
    m.home,
    m.patients,
    m.registerPatient,
    m.appointments,
    m.walkIn,
    m.visits,
    m.queue,
    m.schedules,
    m.beds,
    m.packages,
  ],
  DOCTOR: [
    m.home,
    m.patients,
    m.myQueue,
    m.treatmentPlans,
    m.therapySchedule,
    m.mySessions,
    m.beds,
    m.clinicalSettings,
  ],
  NURSE: [m.home, m.patients, m.beds],
  THERAPIST: [m.home, m.patients, m.treatmentPlans, m.therapySchedule, m.mySessions],
  PHARMACIST: [
    m.home,
    m.patients,
    m.prescriptions,
    m.pharmacy,
    m.stockLedger,
    m.stockAlerts,
    m.medicines,
    m.reports,
    m.sync,
    m.clashes,
  ],
  CASHIER: [m.home, m.patients, m.packages, m.billing, m.reports, m.sync, m.clashes],
  STORE1_KEEPER: [m.home, m.store1, m.store1Requests, m.reports, m.sync, m.clashes],
  STORE2_KEEPER: [m.home, m.store2, m.reports, m.sync, m.clashes],
}

const grants = defaultRoleGrants()
const roles = Object.keys(EXPECTED_MENU)

describe('seeded roles', () => {
  beforeEach(() => {
    sessionStorage.clear()
    document.body.innerHTML = ''
  })

  it('reads every default role from the backend seed', () => {
    expect(Object.keys(grants).sort()).toEqual([...roles].sort())
  })

  it.each(roles)('%s sees only its own menu', async (role) => {
    await mountApp(
      '/',
      testUser({ roles: [{ code: role, name: role }], permissions: grants[role] }),
    )
    expect(menuLabels()).toEqual(EXPECTED_MENU[role])
  })

  it.each(roles)('%s gets "No access" on a screen outside its permissions', async (role) => {
    const permissions = grants[role]!
    const forbidden = MENU.filter((item) => !opens(item, permissions))
    expect(forbidden.length).toBeGreaterThan(0)
    const { wrapper, router } = await mountApp(
      '/',
      testUser({ roles: [{ code: role, name: role }], permissions }),
    )
    for (const item of forbidden) {
      await router.push(item.path) // typed in the address bar, not clicked
      await flushPromises()
      expect(router.currentRoute.value.name, `${role} ${item.path}`).toBe('no-access')
      expect(wrapper.text()).toContain(messages.en.noAccess.title)
    }
  })

  it.each(roles)('%s can open every screen in its menu', async (role) => {
    const permissions = grants[role]!
    const { router } = await mountApp(
      '/',
      testUser({ roles: [{ code: role, name: role }], permissions }),
    )
    for (const item of MENU.filter((i) => opens(i, permissions))) {
      await router.push(item.path)
      await flushPromises()
      expect(router.currentRoute.value.name).toBe(item.name)
    }
  })

  it.each(roles)('%s has its own home placeholder', async (role) => {
    const { wrapper } = await mountApp(
      '/',
      testUser({ roles: [{ code: role, name: role }], permissions: grants[role] }),
    )
    const note = (messages.en.home.roles as Record<string, string>)[role]
    expect(note).toBeTruthy()
    expect(wrapper.get('.role-home').text()).toContain(note)
  })

  it('shows the duplicate review entry only with duplicate.review', async () => {
    await mountApp('/', testUser({ permissions: ['patient.view'] }))
    expect(menuLabels()).not.toContain(m.duplicates)
    document.body.innerHTML = ''
    await mountApp('/', testUser({ permissions: ['patient.view', 'duplicate.review'] }))
    expect(menuLabels()).toContain(m.duplicates)
  })

  it('falls back to a generic home for a role the app does not know', async () => {
    const { wrapper } = await mountApp(
      '/',
      testUser({ roles: [{ code: 'NEW_ROLE', name: 'New' }] }),
    )
    expect(wrapper.get('.role-home').text()).toContain(messages.en.home.roles.generic)
  })

  it('adds up the permissions of a user who holds two roles', async () => {
    const permissions = [...new Set([...grants.RECEPTION!, ...grants.CASHIER!])]
    await mountApp('/', testUser({ permissions }))
    expect(menuLabels()).toEqual(expect.arrayContaining([m.appointments, m.billing, m.reports]))
    await flushPromises()
  })
})
