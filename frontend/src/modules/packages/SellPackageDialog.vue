<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ApiRequestError } from '../../core/http/apiError'
import type { LocaleCode } from '../../core/i18n'
import { formatLkr, formatNumber } from '../../core/i18n/formats'
import { useOnline } from '../../core/useOnline'
import { errorKey, isConflict } from '../settings/formatError'
import type { SaleOffer, SoldPackage, SoldPackagesApi } from './api'
import { nameIn, PID_MAX } from './packageForm'

/** Sells one package at one of the patient's visits of today (AHMS-53). Shown for one sale, then removed. */
const props = defineProps<{ api: SoldPackagesApi }>()
const emit = defineEmits<{ close: []; sold: [sold: SoldPackage] }>()
const NOT_FOUND = 404

const { t, te, locale } = useI18n()
const online = useOnline()
// One key for the whole dialog: a second try after a lost answer finds the sale instead of making another.
const requestKey = crypto.randomUUID()

const pid = ref('')
const offer = ref<SaleOffer | null>(null)
const visitId = ref<number | null>(null)
const packageId = ref<number | null>(null)
const failure = ref('')
const busy = ref(false)

const lang = computed(() => locale.value as LocaleCode)
const canSend = computed(() => online.value && !busy.value)
const canSell = computed(
  () =>
    canSend.value &&
    visitId.value !== null &&
    packageId.value !== null &&
    offer.value?.validityDays != null,
)
const visitChoices = computed(() =>
  (offer.value?.visits ?? []).map((visit) => ({
    value: visit.visitId,
    title: `${visit.visitNo} · ${t(`registration.patientType.${visit.visitType}`)}`,
  })),
)
const packageChoices = computed(() =>
  (offer.value?.packages ?? []).map((row) => ({
    value: row.id,
    title: t('packages.choice', {
      name: nameIn(lang.value, row),
      sessions: formatNumber(row.sessions, lang.value),
      price: row.price === null ? t('packages.noPrice') : formatLkr(row.price, lang.value),
    }),
  })),
)

/** Runs one call at a time and shows why it was refused. */
async function send(work: () => Promise<void>, refusal: (error: unknown) => string) {
  failure.value = ''
  busy.value = true
  try {
    await work()
  } catch (error) {
    failure.value = refusal(error)
  } finally {
    busy.value = false
  }
}

async function find() {
  const wanted = pid.value.trim()
  if (!wanted || !canSend.value) return
  offer.value = null
  await send(
    async () => {
      const found = await props.api.lookup(wanted)
      visitId.value = found.visits.length === 1 ? found.visits[0]!.visitId : null
      packageId.value = null
      offer.value = found
    },
    (error) =>
      error instanceof ApiRequestError && error.status === NOT_FOUND
        ? 'packages.unknownPatient'
        : errorKey(error),
  )
}

function saleRefusal(error: unknown): string {
  if (isConflict(error)) return 'packages.alreadySold'
  const field = error instanceof ApiRequestError ? error.apiError.fieldErrors[0]?.field : undefined
  return field && te(`packages.refused.${field}`) ? `packages.refused.${field}` : errorKey(error)
}

async function sell() {
  const visit = visitId.value
  const chosen = packageId.value
  if (!canSell.value || visit === null || chosen === null) return
  await send(async () => {
    emit('sold', await props.api.sell({ visitId: visit, packageId: chosen, requestKey }))
  }, saleRefusal)
}
</script>

<template>
  <!-- It stays open while sending, so the answer has somewhere to show. -->
  <v-dialog
    :model-value="true"
    max-width="640"
    :persistent="busy"
    @update:model-value="emit('close')"
  >
    <v-card data-test="sell-dialog">
      <v-card-title>{{ t('packages.sell') }}</v-card-title>
      <v-card-text>
        <v-alert v-if="!online" type="warning" class="mb-3">{{ t('packages.offline') }}</v-alert>
        <v-alert v-if="failure" type="error" class="mb-3" data-test="sell-error">{{
          t(failure)
        }}</v-alert>
        <form class="d-flex flex-wrap ga-2 align-center" data-test="find" @submit.prevent="find">
          <v-text-field
            v-model="pid"
            :label="t('packages.pid')"
            :maxlength="PID_MAX"
            hide-details
            data-test="sale-pid"
          />
          <v-btn type="submit" :disabled="!canSend">{{ t('packages.find') }}</v-btn>
        </form>
        <form v-if="offer" id="sell-form" class="mt-4" data-test="sell-form" @submit.prevent="sell">
          <p class="mb-3" data-test="sale-patient">{{ offer.patientName }} ({{ offer.pid }})</p>
          <v-alert v-if="!offer.visits.length" type="info" class="mb-3" data-test="no-visit">{{
            t('packages.noVisit')
          }}</v-alert>
          <v-alert
            v-if="offer.validityDays === null"
            type="info"
            class="mb-3"
            data-test="no-validity"
            >{{ t('packages.refused.packageValidity') }}</v-alert
          >
          <v-alert v-if="!offer.packages.length" type="info" class="mb-3" data-test="no-packages">{{
            t('packages.noPackages')
          }}</v-alert>
          <v-select
            v-model="visitId"
            :items="visitChoices"
            :label="t('packages.visit')"
            data-test="sale-visit"
          />
          <v-select
            v-model="packageId"
            :items="packageChoices"
            :label="t('packages.package')"
            data-test="sale-package"
          />
          <p v-if="offer.validityDays !== null" data-test="validity">
            {{ t('packages.validity', { days: formatNumber(offer.validityDays, lang) }) }}
          </p>
        </form>
      </v-card-text>
      <v-card-actions>
        <v-spacer />
        <v-btn :disabled="busy" @click="emit('close')">{{ t('packages.close') }}</v-btn>
        <v-btn
          type="submit"
          form="sell-form"
          color="primary"
          :loading="busy"
          :disabled="!canSell"
          data-test="confirm-sell"
          >{{ t('packages.sellConfirm') }}</v-btn
        >
      </v-card-actions>
    </v-card>
  </v-dialog>
</template>
