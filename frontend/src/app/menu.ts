import type { RouteLocationRaw } from 'vue-router'

export interface MenuItem {
  /** Route name. */
  name: string
  path: string
  /** Locale key of the label. */
  labelKey: string
  /** Permission key needed to see the item and open the screen; none means every signed-in user. */
  permission?: string
  /** A second key, for a screen that cannot work with the first alone. */
  alsoNeeds?: string
  /** True until the module that owns the screen registers its own route (see router.ts). */
  placeholder?: boolean
}

export const toRoute = (item: MenuItem): RouteLocationRaw => ({ name: item.name })

/**
 * The side menu and, for placeholders, the routes. Each entry needs one permission key from the catalogue
 * (docs/security/rbac-permissions.md); a module replaces its placeholder with the real screen.
 * The server still checks every action: hiding an item is a convenience, not security.
 */
export const MENU: readonly MenuItem[] = [
  { name: 'home', path: '/', labelKey: 'menu.home' },
  {
    name: 'patients',
    path: '/patients',
    labelKey: 'menu.patients',
    permission: 'patient.view',
  },
  {
    name: 'register-patient',
    path: '/patients/register',
    labelKey: 'menu.registerPatient',
    permission: 'patient.create',
  },
  {
    name: 'duplicates',
    path: '/patients/duplicates',
    labelKey: 'menu.duplicates',
    permission: 'duplicate.review',
  },
  {
    name: 'appointments',
    path: '/appointments',
    labelKey: 'menu.appointments',
    permission: 'appointment.manage',
  },
  {
    name: 'walk-in',
    path: '/walk-in',
    labelKey: 'menu.walkIn',
    permission: 'appointment.manage',
  },
  {
    name: 'visits',
    path: '/visits',
    labelKey: 'menu.visits',
    permission: 'appointment.manage',
  },
  {
    name: 'queue',
    path: '/queue',
    labelKey: 'menu.queue',
    permission: 'appointment.manage',
  },
  {
    name: 'schedules',
    path: '/schedules',
    labelKey: 'menu.schedules',
    permission: 'appointment.manage',
  },
  {
    name: 'my-queue',
    path: '/my-queue',
    labelKey: 'menu.myQueue',
    permission: 'queue.serve',
  },
  {
    name: 'treatment-plans',
    path: '/treatment-plans',
    labelKey: 'menu.treatmentPlans',
    permission: 'treatment.plan.manage',
  },
  {
    name: 'therapy-schedule',
    path: '/therapy-schedule',
    labelKey: 'menu.therapySchedule',
    permission: 'treatment.plan.manage',
  },
  {
    name: 'my-sessions',
    path: '/my-sessions',
    labelKey: 'menu.mySessions',
    permission: 'therapy.session.record',
  },
  {
    name: 'beds',
    path: '/beds',
    labelKey: 'menu.beds',
    permission: 'bed.allocate',
  },
  {
    name: 'clinicalSettings',
    path: '/clinical-settings',
    labelKey: 'menu.clinicalSettings',
    permission: 'settings.clinical.approve',
  },
  {
    name: 'prescriptions',
    path: '/pharmacy/prescriptions',
    labelKey: 'menu.prescriptions',
    permission: 'prescription.enter',
  },
  {
    name: 'pharmacy',
    path: '/pharmacy',
    labelKey: 'menu.pharmacy',
    permission: 'pharmacy.dispense',
    placeholder: true,
  },
  {
    name: 'stock-ledger',
    path: '/pharmacy/stock',
    labelKey: 'menu.stockLedger',
    permission: 'inventory.view',
  },
  {
    name: 'stock-alerts',
    path: '/pharmacy/stock-alerts',
    labelKey: 'menu.stockAlerts',
    permission: 'inventory.view',
  },
  {
    name: 'medicines',
    path: '/pharmacy/medicines',
    labelKey: 'menu.medicines',
    permission: 'catalogue.manage',
  },
  {
    name: 'packages',
    path: '/packages',
    labelKey: 'menu.packages',
    permission: 'package.sell',
  },
  {
    name: 'billing',
    path: '/billing',
    labelKey: 'menu.billing',
    permission: 'invoice.create',
    placeholder: true,
  },
  {
    name: 'store1',
    path: '/stores/head-office',
    labelKey: 'menu.store1',
    permission: 'store1.view',
  },
  {
    name: 'store1-requests',
    path: '/stores/head-office/requests',
    labelKey: 'menu.store1Requests',
    permission: 'store1.issue',
    alsoNeeds: 'transfer.receive',
  },
  {
    name: 'store2',
    path: '/stores/manufacturing',
    labelKey: 'menu.store2',
    permission: 'store2.view',
    placeholder: true,
  },
  {
    name: 'reports',
    path: '/reports',
    labelKey: 'menu.reports',
    permission: 'report.view',
  },
  {
    name: 'sync',
    path: '/sync',
    labelKey: 'menu.sync',
    permission: 'sync.status.view',
  },
  {
    name: 'clashes',
    path: '/sync/clashes',
    labelKey: 'menu.clashes',
    permission: 'conflict.resolve',
  },
  {
    name: 'users',
    path: '/admin/users',
    labelKey: 'menu.users',
    permission: 'user.manage',
  },
  {
    name: 'doctors',
    path: '/admin/doctors',
    labelKey: 'menu.doctors',
    permission: 'user.manage',
  },
  {
    name: 'therapists',
    path: '/admin/therapists',
    labelKey: 'menu.therapists',
    permission: 'user.manage',
  },
  {
    name: 'roles',
    path: '/admin/roles',
    labelKey: 'menu.roles',
    permission: 'role.manage',
  },
  {
    name: 'audit',
    path: '/admin/audit',
    labelKey: 'menu.audit',
    permission: 'audit.view',
  },
  {
    name: 'settings',
    path: '/admin/settings',
    labelKey: 'menu.settings',
    permission: 'settings.edit',
  },
  {
    name: 'price-list',
    path: '/admin/prices',
    labelKey: 'menu.priceList',
    permission: 'settings.edit',
  },
  {
    name: 'therapies',
    path: '/admin/therapies',
    labelKey: 'menu.therapies',
    permission: 'settings.edit',
  },
  {
    name: 'ward-setup',
    path: '/admin/wards',
    labelKey: 'menu.wardSetup',
    permission: 'settings.edit',
  },
  {
    name: 'therapy-rooms',
    path: '/admin/therapy-rooms',
    labelKey: 'menu.therapyRooms',
    permission: 'settings.edit',
  },
  {
    name: 'package-catalogue',
    path: '/admin/packages',
    labelKey: 'menu.packageCatalogue',
    permission: 'settings.edit',
  },
  {
    name: 'reference-data-admin',
    path: '/admin/reference-data',
    labelKey: 'menu.referenceData',
    permission: 'settings.edit',
  },
  {
    name: 'number-sequences-admin',
    path: '/admin/number-sequences',
    labelKey: 'menu.numberSequences',
    permission: 'settings.edit',
  },
  {
    name: 'this-computer',
    path: '/admin/this-computer',
    labelKey: 'menu.thisComputer',
    permission: 'settings.edit',
  },
]
