<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { useOnline } from '../../core/useOnline'
import type { ReferenceDataApi } from '../reference-data/api'
import { errorKey, isConflict } from '../settings/formatError'
import type { Page } from '../stock/api'
import PageButtons from '../stock/PageButtons.vue'
import { useStockText } from '../stock/useStockText'
import { createStore1Api, type Store1Api, type Transfer } from './api'

const props = defineProps<{ api?: Store1Api; refApi?: ReferenceDataApi }>()
const api = props.api ?? createStore1Api()
const { t } = useI18n()
const auth = useAuthStore()
const text = useStockText(props.refApi)
const online = useOnline()

const requests = ref<Page<Transfer> | null>(null)
/** What is being sent, by line id; each starts at the requested quantity. */
const sending = reactive<Record<number, string>>({})
const reasons = reactive<Record<number, string>>({})
const failure = ref('')
const done = ref('')
const busy = ref(false)

const mayIssue = computed(() => auth.hasFull('transfer.issue'))
const blocked = computed(() => busy.value || !online.value)

async function load(page = 0): Promise<void> {
  try {
    const result = await api.requests(page)
    // The last request of a later page was just dealt with.
    if (!result.items.length && page > 0) return load(page - 1)
    for (const request of result.items) {
      // Only new lines: reading again must not replace what the keeper has typed.
      for (const line of request.lines) sending[line.lineId] ??= String(line.qtyRequested)
    }
    requests.value = result
  } catch (error) {
    failure.value = errorKey(error)
  }
}

async function act(request: Transfer, action: () => Promise<void>, message: string) {
  // Enter in the reason box reaches here even while the buttons are disabled.
  if (blocked.value) return
  failure.value = ''
  done.value = ''
  busy.value = true
  try {
    await action()
    done.value = t(message, { number: request.transferNo })
  } catch (error) {
    // A 409 here is either a change by someone else or not enough stock; the list is read again either way.
    failure.value = isConflict(error) ? 'store1.requests.conflict' : errorKey(error)
  }
  await load(requests.value?.page ?? 0)
  busy.value = false
}

function issue(request: Transfer) {
  const lines = request.lines.map((line) => {
    const typed = String(sending[line.lineId] ?? '').trim()
    // Number('') is 0, and a blank box must not send nothing of an item.
    return { lineId: line.lineId, qty: typed ? Number(typed) : NaN, unitCode: line.baseUnitCode }
  })
  if (lines.some((line) => !(line.qty >= 0)) || !lines.some((line) => line.qty > 0)) {
    failure.value = 'store1.requests.badQuantity'
    return
  }
  void act(
    request,
    () => api.issue(request.id, request.lockVersion, lines),
    'store1.requests.issued',
  )
}

function reject(request: Transfer) {
  const reason = (reasons[request.id] ?? '').trim()
  if (!reason) {
    failure.value = 'store1.requests.reasonNeeded'
    return
  }
  void act(
    request,
    () => api.reject(request.id, request.lockVersion, reason),
    'store1.requests.rejected',
  )
}

onMounted(() => void load())
</script>

<template>
  <h1 class="text-h4 mb-2">{{ t('menu.store1Requests') }}</h1>
  <p class="mb-4">{{ t('store1.requests.intro') }}</p>
  <v-alert v-if="!online" type="warning" class="mb-4" data-test="offline">{{
    t('store1.requests.offline')
  }}</v-alert>
  <v-alert v-if="failure" type="error" class="mb-4" data-test="error">{{ t(failure) }}</v-alert>
  <v-alert v-if="done" type="success" class="mb-4" data-test="done">{{ done }}</v-alert>
  <p v-if="requests && !requests.items.length" data-test="none">{{ t('store1.requests.none') }}</p>

  <v-card
    v-for="request in requests?.items ?? []"
    :key="request.id"
    class="pa-4 mb-4"
    :data-test="`request-${request.id}`"
  >
    <h2 class="text-h6">{{ request.transferNo }}</h2>
    <p class="mb-2">{{ text.dateTime(request.requestedAt) }}</p>
    <form @submit.prevent="issue(request)">
      <v-table density="compact">
        <thead>
          <tr>
            <th scope="col">{{ t('stock.column.item') }}</th>
            <th scope="col">{{ t('store1.requests.asked') }}</th>
            <th v-if="mayIssue" scope="col">{{ t('store1.requests.send') }}</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="line in request.lines" :key="line.lineId">
            <td>{{ line.itemName }}</td>
            <td>{{ text.number(line.qtyRequested) }} {{ text.unit(line.baseUnitCode) }}</td>
            <td v-if="mayIssue">
              <v-text-field
                v-model="sending[line.lineId]"
                type="number"
                min="0"
                step="any"
                density="compact"
                hide-details
                max-width="180"
                :suffix="text.unit(line.baseUnitCode)"
                :aria-label="t('store1.requests.sendItem', { item: line.itemName })"
                :data-test="`send-${line.lineId}`"
              />
            </td>
          </tr>
        </tbody>
      </v-table>
      <div v-if="mayIssue" class="d-flex flex-wrap ga-2 mt-3 align-center">
        <v-btn
          type="submit"
          color="primary"
          :disabled="blocked"
          :data-test="`issue-${request.id}`"
          >{{ t('store1.requests.issue') }}</v-btn
        >
        <v-text-field
          v-model="reasons[request.id]"
          :label="t('store1.requests.reason')"
          maxlength="500"
          hide-details
          density="compact"
          min-width="220"
          :data-test="`reason-${request.id}`"
          @keydown.enter.prevent="reject(request)"
        />
        <v-btn :disabled="blocked" :data-test="`reject-${request.id}`" @click="reject(request)">{{
          t('store1.requests.reject')
        }}</v-btn>
      </div>
    </form>
  </v-card>
  <PageButtons
    v-if="requests"
    name="requests"
    :page="requests.page"
    :total-pages="requests.totalPages"
    @go="load"
  />
</template>
