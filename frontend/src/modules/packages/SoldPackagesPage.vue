<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import type { LocaleCode } from '../../core/i18n'
import { formatDate, formatNumber } from '../../core/i18n/formats'
import { useOnline } from '../../core/useOnline'
import { errorKey, isConflict } from '../settings/formatError'
import {
  createSoldPackagesApi,
  PACKAGE_STATES,
  type PackageState,
  type SoldPackage,
  type SoldPackagePage,
  type SoldPackagesApi,
} from './api'
import { nameIn, PID_MAX, REASON_MAX } from './packageForm'
import SellPackageDialog from './SellPackageDialog.vue'

/** Packages sold to patients and what is left of them (AHMS-53). */
const props = defineProps<{ api?: SoldPackagesApi }>()
const api = props.api ?? createSoldPackagesApi()
const { t, locale } = useI18n()
const auth = useAuthStore()
const online = useOnline()

const pid = ref('')
const state = ref<PackageState | null>(null)
/** What the list shows; typing alone does not change it. */
let asked = { pid: '', state: null as PackageState | null }
const page = ref(1)
const found = ref<SoldPackagePage | null>(null)
const failure = ref('')
const done = ref('')
const selling = ref(false)
const cancelling = ref<SoldPackage | null>(null)
const reason = ref('')
const cancelFailure = ref('')
const busy = ref(false)
let loadSeq = 0

const lang = computed(() => locale.value as LocaleCode)
const canSell = computed(() => auth.hasFull('package.sell'))
const canCancel = computed(() => auth.hasFull('package.cancel'))
const stateChoices = computed(() =>
  PACKAGE_STATES.map((value) => ({ value, title: t(`packages.state.${value}`) })),
)
const packageName = (row: SoldPackage) =>
  nameIn(lang.value, {
    nameEn: row.packageNameEn,
    nameSi: row.packageNameSi,
    nameTa: row.packageNameTa,
  })

async function load() {
  const seq = ++loadSeq
  try {
    const result = await api.search(asked.pid, asked.state, page.value - 1)
    if (seq !== loadSeq) return
    found.value = result
    failure.value = ''
  } catch (error) {
    if (seq === loadSeq) failure.value = errorKey(error)
  }
}

async function search() {
  asked = { pid: pid.value.trim(), state: state.value }
  page.value = 1
  done.value = ''
  await load()
}

async function turn(to: number) {
  page.value = to
  await load()
}

/** Shows the new package first, whatever was searched before. */
async function sold(row: SoldPackage) {
  selling.value = false
  pid.value = row.pid
  state.value = null
  await search()
  done.value = t('packages.sold', { no: row.entitlementNo })
}

/** Reads again also when nothing seemed saved: the answer may be lost and the package sold. */
async function closed() {
  selling.value = false
  cancelling.value = null
  await load()
}

function askCancel(row: SoldPackage) {
  cancelling.value = row
  reason.value = ''
  cancelFailure.value = ''
  done.value = ''
}

async function cancel() {
  const row = cancelling.value
  if (!row || busy.value || !online.value) return
  const why = reason.value.trim()
  if (!why) {
    cancelFailure.value = 'packages.reasonNeeded'
    return
  }
  busy.value = true
  try {
    await api.cancel(row.id, why)
    cancelling.value = null
    await load()
    done.value = t('packages.cancelled', { no: row.entitlementNo })
  } catch (error) {
    cancelFailure.value = isConflict(error) ? 'packages.cancelRefused' : errorKey(error)
  } finally {
    busy.value = false
  }
}

onMounted(load)
</script>

<template>
  <h1 class="text-h4 mb-2">{{ t('packages.title') }}</h1>
  <p class="mb-4">{{ t('packages.intro') }}</p>
  <v-alert v-if="!online" type="warning" class="mb-4" data-test="offline">{{
    t('packages.offline')
  }}</v-alert>
  <v-alert v-if="failure" type="error" class="mb-4" data-test="error">{{ t(failure) }}</v-alert>
  <v-alert v-if="done" type="success" class="mb-4" data-test="done">{{ done }}</v-alert>

  <v-card class="pa-4">
    <form data-test="search" @submit.prevent="search">
      <v-row align="center">
        <v-col cols="12" sm="4">
          <v-text-field
            v-model="pid"
            :label="t('packages.pid')"
            :maxlength="PID_MAX"
            hide-details
            data-test="pid"
          />
        </v-col>
        <v-col cols="12" sm="4">
          <v-select
            v-model="state"
            :items="stateChoices"
            :label="t('packages.stateLabel')"
            clearable
            hide-details
            data-test="state"
          />
        </v-col>
        <v-col cols="12" sm="4" class="d-flex flex-wrap ga-2">
          <v-btn type="submit" :disabled="!online">{{ t('packages.search') }}</v-btn>
          <v-btn
            v-if="canSell"
            color="primary"
            :disabled="!online"
            data-test="sell"
            @click="selling = true"
            >{{ t('packages.sell') }}</v-btn
          >
        </v-col>
      </v-row>
    </form>

    <p v-if="found && !found.items.length" class="mt-4" data-test="empty">
      {{ t('packages.empty') }}
    </p>
    <v-table v-else-if="found" density="compact" class="mt-4">
      <thead>
        <tr>
          <th scope="col">{{ t('packages.number') }}</th>
          <th scope="col">{{ t('packages.patient') }}</th>
          <th scope="col">{{ t('packages.package') }}</th>
          <th scope="col">{{ t('packages.used') }}</th>
          <th scope="col">{{ t('packages.left') }}</th>
          <th scope="col">{{ t('packages.validTo') }}</th>
          <th scope="col">{{ t('packages.stateLabel') }}</th>
          <th v-if="canCancel" scope="col">{{ t('packages.actions') }}</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="row in found.items" :key="row.id" data-test="sold-package">
          <td>{{ row.entitlementNo }}</td>
          <td>{{ row.patientName }} ({{ row.pid }})</td>
          <td>{{ packageName(row) }}</td>
          <td>
            {{
              t('packages.usedOf', {
                used: formatNumber(row.sessionsUsed, lang),
                total: formatNumber(row.sessionsTotal, lang),
              })
            }}
          </td>
          <td>{{ formatNumber(row.sessionsTotal - row.sessionsUsed, lang) }}</td>
          <td>{{ formatDate(row.validTo, lang) }}</td>
          <td>
            <v-chip
              size="small"
              :color="row.state === 'NEARLY_USED' ? 'warning' : undefined"
              data-test="package-state"
              >{{ t(`packages.state.${row.state}`) }}</v-chip
            >
            <span v-if="!row.charged" class="ml-2" data-test="not-charged">{{
              t('packages.notCharged')
            }}</span>
          </td>
          <td v-if="canCancel">
            <v-btn
              v-if="row.cancellable"
              size="small"
              variant="text"
              :disabled="!online"
              :aria-label="t('packages.cancelName', { no: row.entitlementNo })"
              data-test="cancel"
              @click="askCancel(row)"
              >{{ t('packages.cancel') }}</v-btn
            >
          </td>
        </tr>
      </tbody>
    </v-table>
    <v-pagination
      v-if="found && found.totalPages > 1"
      :model-value="page"
      :length="found.totalPages"
      @update:model-value="turn"
    />
  </v-card>

  <SellPackageDialog v-if="selling" :api="api" @close="closed" @sold="sold" />

  <v-dialog
    :model-value="cancelling !== null"
    max-width="560"
    :persistent="busy"
    @update:model-value="closed"
  >
    <v-card v-if="cancelling" data-test="cancel-dialog">
      <v-card-title class="text-wrap">{{
        t('packages.cancelName', { no: cancelling.entitlementNo })
      }}</v-card-title>
      <form data-test="cancel-form" @submit.prevent="cancel">
        <v-card-text>
          <p class="mb-3">{{ t('packages.cancelExplain') }}</p>
          <v-alert v-if="cancelFailure" type="error" class="mb-3" data-test="cancel-error">{{
            t(cancelFailure)
          }}</v-alert>
          <v-textarea
            v-model="reason"
            :label="t('packages.reason')"
            :maxlength="REASON_MAX"
            rows="2"
            data-test="reason"
          />
        </v-card-text>
        <v-card-actions>
          <v-spacer />
          <v-btn :disabled="busy" @click="closed">{{ t('packages.close') }}</v-btn>
          <v-btn type="submit" color="error" :loading="busy" :disabled="!online">{{
            t('packages.cancel')
          }}</v-btn>
        </v-card-actions>
      </form>
    </v-card>
  </v-dialog>
</template>
