import { createRouter, createWebHistory, type RouteRecordRaw, type RouterHistory } from 'vue-router'
import { permissionGuard } from '../core/auth/permissionGuard'
import AuditLogPage from '../modules/audit/AuditLogPage.vue'
import DuplicateReviewPage from '../modules/duplicates/DuplicateReviewPage.vue'
import NumberSequencesPage from '../modules/number-sequences/NumberSequencesPage.vue'
import ReferenceDataAdminPage from '../modules/reference-data/ReferenceDataAdminPage.vue'
import PatientHistoryPage from '../modules/patients/PatientHistoryPage.vue'
import PatientListPage from '../modules/patients/PatientListPage.vue'
import PatientProfilePage from '../modules/patients/PatientProfilePage.vue'
import DoctorsPage from '../modules/opd/DoctorsPage.vue'
import AppointmentsPage from '../modules/opd/AppointmentsPage.vue'
import SchedulesPage from '../modules/opd/SchedulesPage.vue'
import VisitsPage from '../modules/opd/VisitsPage.vue'
import WalkInPage from '../modules/opd/WalkInPage.vue'
import QueueBoardPage from '../modules/queue/QueueBoardPage.vue'
import QueueDisplayPage from '../modules/queue/QueueDisplayPage.vue'
import MyQueuePage from '../modules/queue/MyQueuePage.vue'
import ReportsPage from '../modules/reports/ReportsPage.vue'
import StockAlertsPage from '../modules/stock/StockAlertsPage.vue'
import StockLedgerPage from '../modules/stock/StockLedgerPage.vue'
import Store1Page from '../modules/store1/Store1Page.vue'
import Store1RequestsPage from '../modules/store1/Store1RequestsPage.vue'
import RolesPage from '../modules/roles/RolesPage.vue'
import MedicinesPage from '../modules/medicines/MedicinesPage.vue'
import PrescriptionEntryPage from '../modules/prescriptions/PrescriptionEntryPage.vue'
import UsersPage from '../modules/users/UsersPage.vue'
import RegistrationPage from '../modules/registration/RegistrationPage.vue'
import ClinicalSettingsPage from '../modules/settings/ClinicalSettingsPage.vue'
import PriceListPage from '../modules/price-list/PriceListPage.vue'
import SettingsPage from '../modules/settings/SettingsPage.vue'
import DeviceSetupPage from '../modules/sync/DeviceSetupPage.vue'
import ClashReviewPage from '../modules/sync/ClashReviewPage.vue'
import TherapiesPage from '../modules/therapies/TherapiesPage.vue'
import PackageCataloguePage from '../modules/packages/PackageCataloguePage.vue'
import SoldPackagesPage from '../modules/packages/SoldPackagesPage.vue'
import MySessionsPage from '../modules/therapy-schedule/MySessionsPage.vue'
import TherapistsPage from '../modules/therapy-schedule/TherapistsPage.vue'
import BedBoardPage from '../modules/ipd/BedBoardPage.vue'
import WardSetupPage from '../modules/ipd/WardSetupPage.vue'
import TherapyRoomsPage from '../modules/therapy-schedule/TherapyRoomsPage.vue'
import TherapySchedulePage from '../modules/therapy-schedule/TherapySchedulePage.vue'
import TreatmentPlansPage from '../modules/treatment-plans/TreatmentPlansPage.vue'
import SyncStatusPage from '../modules/sync/SyncStatusPage.vue'
import { useAuthStore } from '../core/auth/authStore'
import { MENU } from './menu'
import ChangePasswordPage from './pages/ChangePasswordPage.vue'
import HomePage from './pages/HomePage.vue'
import LoginPage from './pages/LoginPage.vue'
import NoAccessPage from './pages/NoAccessPage.vue'
import NotFoundPage from './pages/NotFoundPage.vue'
import PlaceholderPage from './pages/PlaceholderPage.vue'
import ResetPasswordPage from './pages/ResetPasswordPage.vue'

declare module 'vue-router' {
  interface RouteMeta {
    /** Locale key of the screen title, for placeholder screens. */
    titleKey?: string
    /** Shown without the menu, the header and the idle lock (the waiting-room screen). */
    fullScreen?: boolean
    /** The screen is blocked while offline. */
    needsConnection?: boolean
  }
}

// Screens that change or read what only the server holds (Q3), by route name. Refunds and discounts
// join this list when their screens are built.
const NEEDS_CONNECTION = [
  'settings',
  'clinicalSettings',
  'reference-data-admin',
  'number-sequences-admin',
  'roles',
  'users',
  'this-computer',
  'price-list',
  'therapies',
  'package-catalogue',
  'packages',
  'treatment-plans',
  'therapy-schedule',
  'therapy-rooms',
  'ward-setup',
  'therapists',
  'clashes',
  'stock-ledger',
  'stock-alerts',
  'store1',
  'store1-requests',
  'medicines',
  'appointments',
  'schedules',
  'doctors',
  'reports',
  'my-queue',
  'patient-history',
  'change-password',
]

// Screens whose module is not built yet. Same permission as their menu entry.
const placeholderRoutes: RouteRecordRaw[] = MENU.filter((item) => item.placeholder).map((item) => ({
  path: item.path,
  name: item.name,
  component: PlaceholderPage,
  meta: { permission: item.permission, titleKey: item.labelKey },
}))

export function createAppRouter(history: RouterHistory = createWebHistory()) {
  const router = createRouter({
    history,
    routes: [
      { path: '/', name: 'home', component: HomePage },
      { path: '/login', name: 'login', component: LoginPage, meta: { public: true } },
      {
        path: '/reset-password',
        name: 'reset-password',
        component: ResetPasswordPage,
        meta: { public: true },
      },
      ...placeholderRoutes,
      // Every signed-in user: no permission (AHMS-258).
      { path: '/account/password', name: 'change-password', component: ChangePasswordPage },
      {
        path: '/patients/register',
        name: 'register-patient',
        component: RegistrationPage,
        meta: { permission: 'patient.create' },
      },
      {
        path: '/patients',
        name: 'patients',
        component: PatientListPage,
        meta: { permission: 'patient.view' },
      },
      {
        path: '/patients/:id(\\d+)',
        name: 'patient-profile',
        component: PatientProfilePage,
        props: (route) => ({ id: Number(route.params.id) }),
        meta: { permission: 'patient.view' },
      },
      {
        path: '/patients/:id(\\d+)/history',
        name: 'patient-history',
        component: PatientHistoryPage,
        props: (route) => ({ id: Number(route.params.id) }),
        meta: { permission: 'consultation.view' },
      },
      {
        path: '/patients/duplicates',
        name: 'duplicates',
        component: DuplicateReviewPage,
        meta: { permission: 'duplicate.review' },
      },
      {
        path: '/admin/audit',
        name: 'audit',
        component: AuditLogPage,
        meta: { permission: 'audit.view' },
      },
      {
        path: '/admin/settings',
        name: 'settings',
        component: SettingsPage,
        meta: { permission: 'settings.edit' },
      },
      {
        path: '/admin/prices',
        name: 'price-list',
        component: PriceListPage,
        meta: { permission: 'settings.edit' },
      },
      {
        path: '/admin/therapies',
        name: 'therapies',
        component: TherapiesPage,
        meta: { permission: 'settings.edit' },
      },
      {
        path: '/admin/packages',
        name: 'package-catalogue',
        component: PackageCataloguePage,
        meta: { permission: 'settings.edit' },
      },
      {
        path: '/packages',
        name: 'packages',
        component: SoldPackagesPage,
        meta: { permission: 'package.sell' },
      },
      {
        path: '/treatment-plans',
        name: 'treatment-plans',
        component: TreatmentPlansPage,
        meta: { permission: 'treatment.plan.manage' },
      },
      {
        path: '/therapy-schedule',
        name: 'therapy-schedule',
        component: TherapySchedulePage,
        meta: { permission: 'treatment.plan.manage' },
      },
      {
        path: '/my-sessions',
        name: 'my-sessions',
        component: MySessionsPage,
        meta: { permission: 'therapy.session.record' },
      },
      {
        path: '/beds',
        name: 'beds',
        component: BedBoardPage,
        meta: { permission: 'bed.allocate' },
      },
      {
        path: '/admin/wards',
        name: 'ward-setup',
        component: WardSetupPage,
        meta: { permission: 'settings.edit' },
      },
      {
        path: '/admin/therapy-rooms',
        name: 'therapy-rooms',
        component: TherapyRoomsPage,
        meta: { permission: 'settings.edit' },
      },
      {
        path: '/admin/therapists',
        name: 'therapists',
        component: TherapistsPage,
        meta: { permission: 'user.manage' },
      },
      {
        path: '/clinical-settings',
        name: 'clinicalSettings',
        component: ClinicalSettingsPage,
        meta: { permission: 'settings.clinical.approve' },
      },
      {
        path: '/pharmacy/prescriptions',
        name: 'prescriptions',
        component: PrescriptionEntryPage,
        meta: { permission: 'prescription.enter' },
      },
      {
        path: '/pharmacy/medicines',
        name: 'medicines',
        component: MedicinesPage,
        meta: { permission: 'catalogue.manage' },
      },
      {
        path: '/stores/head-office',
        name: 'store1',
        component: Store1Page,
        meta: { permission: 'store1.view' },
      },
      {
        path: '/stores/head-office/requests',
        name: 'store1-requests',
        component: Store1RequestsPage,
        meta: { permission: 'store1.issue', alsoNeeds: 'transfer.receive' },
      },
      {
        path: '/admin/users',
        name: 'users',
        component: UsersPage,
        meta: { permission: 'user.manage' },
      },
      {
        path: '/admin/roles',
        name: 'roles',
        component: RolesPage,
        meta: { permission: 'role.manage' },
      },
      {
        path: '/admin/reference-data',
        name: 'reference-data-admin',
        component: ReferenceDataAdminPage,
        meta: { permission: 'settings.edit' },
      },
      {
        path: '/admin/number-sequences',
        name: 'number-sequences-admin',
        component: NumberSequencesPage,
        meta: { permission: 'settings.edit' },
      },
      {
        path: '/sync',
        name: 'sync',
        component: SyncStatusPage,
        meta: { permission: 'sync.status.view' },
      },
      {
        path: '/sync/clashes',
        name: 'clashes',
        component: ClashReviewPage,
        meta: { permission: 'conflict.resolve' },
      },
      {
        path: '/walk-in',
        name: 'walk-in',
        component: WalkInPage,
        meta: { permission: 'appointment.manage' },
      },
      {
        path: '/visits',
        name: 'visits',
        component: VisitsPage,
        meta: { permission: 'appointment.manage' },
      },
      {
        path: '/appointments',
        name: 'appointments',
        component: AppointmentsPage,
        meta: { permission: 'appointment.manage' },
      },
      {
        path: '/schedules',
        name: 'schedules',
        component: SchedulesPage,
        meta: { permission: 'appointment.manage' },
      },
      {
        path: '/admin/doctors',
        name: 'doctors',
        component: DoctorsPage,
        meta: { permission: 'user.manage' },
      },
      {
        path: '/queue',
        name: 'queue',
        component: QueueBoardPage,
        meta: { permission: 'appointment.manage' },
      },
      {
        path: '/my-queue',
        name: 'my-queue',
        component: MyQueuePage,
        meta: { permission: 'queue.serve' },
      },
      {
        path: '/queue/display',
        name: 'queue-display',
        component: QueueDisplayPage,
        meta: { permission: 'appointment.manage', fullScreen: true },
      },
      {
        path: '/pharmacy/stock/:itemId(\\d+)?',
        name: 'stock-ledger',
        component: StockLedgerPage,
        props: (route) => ({
          itemId: route.params.itemId ? Number(route.params.itemId) : undefined,
        }),
        meta: { permission: 'inventory.view' },
      },
      {
        path: '/pharmacy/stock-alerts',
        name: 'stock-alerts',
        component: StockAlertsPage,
        meta: { permission: 'inventory.view' },
      },
      {
        path: '/reports',
        name: 'reports',
        component: ReportsPage,
        meta: { permission: 'report.view' },
      },
      {
        path: '/admin/this-computer',
        name: 'this-computer',
        component: DeviceSetupPage,
        meta: { permission: 'settings.edit' },
      },
      // Development only: the whole route and its page are left out of production builds.
      ...(__OFFLINE_SAMPLE__
        ? [
            {
              path: '/dev/offline-sample',
              name: 'offline-sample',
              component: () => import('../modules/sync/OfflineSamplePage.vue'),
              meta: { permission: 'patient.create' },
            },
          ]
        : []),
      { path: '/no-access', name: 'no-access', component: NoAccessPage },
      { path: '/:pathMatch(.*)*', name: 'not-found', component: NotFoundPage },
    ],
  })
  router.beforeEach((to) => {
    to.meta.needsConnection = NEEDS_CONNECTION.includes(String(to.name))
  })
  router.beforeEach(permissionGuard)
  // A page reached while locked (browser Back, or leaving the waiting-room screen) is opened after the unlock.
  router.afterEach((to, from, failure) => {
    const auth = useAuthStore()
    if (!failure && auth.locked && to.path !== from.path) auth.pageHeld = true
  })
  return router
}
