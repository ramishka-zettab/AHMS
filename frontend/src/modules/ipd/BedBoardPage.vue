<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { unanswered } from '../../core/http/apiError'
import type { LocaleCode } from '../../core/i18n'
import { formatDateTime, formatNumber } from '../../core/i18n/formats'
import { getRecord, putRecord } from '../../core/offline/localStore'
import { countPending, waitingEntries } from '../../core/offline/outbox'
import { pulledPages } from '../../core/offline/pull'
import { isMainOf, useOfflineAction } from '../../core/offline/useOfflineAction'
import { useOnline } from '../../core/useOnline'
import { usePolling } from '../queue/usePolling'
import RefusedChanges from '../sync/RefusedChanges.vue'
import type { ReferenceDataApi } from '../reference-data/api'
import { labelFor } from '../reference-data/labels'
import { useReferenceList } from '../reference-data/useReferenceList'
import { errorKey } from '../settings/formatError'
import { createIpdApi, type BedBoard, type BedChange, type BedState, type IpdApi } from './api'
import { actionKey, BED_STATE, BY_HAND, figures, withChanges, type SavedChange } from './beds'
import type { ShownBed, ShownBoard } from './beds'
import BedStateDialog from './BedStateDialog.vue'

/**
 * Every bed of the user's wards and its state (AHMS-79). Without a connection it shows the board as last received, and
 * only the main computer of a ward may change that ward's beds (Q30).
 */
const props = defineProps<{ api?: IpdApi; refApi?: ReferenceDataApi }>()
const api = props.api ?? createIpdApi()
const COLOURS: Record<BedState, string> = {
  FREE: 'success',
  RESERVED: 'info',
  OCCUPIED: 'primary',
  CLEANING: 'warning',
  BLOCKED: 'error',
}

const { t, locale } = useI18n()
const lang = computed(() => locale.value as LocaleCode)
const online = useOnline()
const auth = useAuthStore()
const sexes = useReferenceList('gender', props.refApi)
/** An offline session has no server token, whatever the browser says about the network. */
const offline = computed(() => !online.value || auth.offline)
/** Only asked whether this computer's own store is open. */
const store = useOfflineAction({ mode: 'OFFLINE_OK', entity: 'bed', type: BED_STATE })
/** The ward whose bed is open in the dialog. */
const changing = ref<{ ward: ShownBoard['wards'][number]; bed: ShownBed } | null>(null)
const outbox = useOfflineAction<SavedChange, 'sent'>({
  mode: 'WARD_MAIN_ONLY',
  ward: () => changing.value?.ward.code ?? '',
  entity: 'bed',
  type: BED_STATE,
  send: async ({ bedId, ...change }) => {
    await api.changeState(bedId, change)
    return 'sent'
  },
})

const board = ref<ShownBoard | null>(null)
/** The server did not answer, so the board is the one kept here. */
const stale = ref(false)
const cutOff = computed(() => offline.value || stale.value)
/** Someone else's changes wait on this computer. They are encrypted for them, so the board cannot show them. */
const othersWaiting = ref(false)
const failure = ref('')
/** Counts loads; an answer to an older one is dropped. */
let loads = 0

const shown = computed(() => figures(board.value?.wards ?? []))
const sexOf = (code: string) => {
  const item = sexes.items.value.find((found) => found.code === code)
  return item ? labelFor(item.labels, lang.value) : code
}
const nameOf = (ward: ShownBoard['wards'][number], bed: ShownBed) =>
  ward.wardType === 'PAYING'
    ? t('beds.room', { number: bed.roomNo })
    : t('beds.bedInRoom', { number: bed.bedNo, room: bed.roomNo })
/** What a refused change tried, on which bed. */
function tried(_type: string, change: SavedChange) {
  const ward = board.value?.wards.find((w) => w.beds.some((bed) => bed.id === change.bedId))
  const bed = ward?.beds.find((found) => found.id === change.bedId)
  const where = ward && bed ? `${ward.name}, ${nameOf(ward, bed)}` : t('beds.unknownBed')
  const what = `${where}: ${t(actionKey(change.from, change.to))}`
  return change.reason ? `${what} (${change.reason})` : what
}
/** A ward's main computer saves here and sends, so it needs its store; any other needs the connection. */
const writable = (ward: ShownBoard['wards'][number]) =>
  !!board.value?.canChange && (isMainOf(ward.code) ? store.allowed.value : !cutOff.value)
const somethingWritable = computed(() => !!board.value?.wards.some(writable))

/** Keeps what was just seen, so that losing the connection never brings back an older board. */
async function keep(live: BedBoard) {
  if (!store.allowed.value) return
  try {
    await putRecord('snapshot', 'bedBoard', live)
  } catch {
    // The store was closed meanwhile; the next pull brings the board.
  }
}

async function read(turn: number): Promise<{ found: BedBoard | null; live: boolean }> {
  if (!offline.value) {
    try {
      const found = await api.board()
      if (turn === loads) await keep(found)
      return { found, live: true }
    } catch (error) {
      if (!unanswered(error) || !store.allowed.value) throw error
    }
  }
  const kept = store.allowed.value && (await getRecord<BedBoard | null>('snapshot', 'bedBoard'))
  return { found: kept || null, live: false }
}

async function load() {
  const turn = ++loads
  try {
    const { found, live } = await read(turn)
    const waiting = found && store.allowed.value ? await waitingEntries<SavedChange>(BED_STATE) : []
    const others =
      store.allowed.value && (await countPending()) > (await countPending(auth.user?.id))
    if (turn !== loads) return
    stale.value = !live
    othersWaiting.value = others
    board.value = found
      ? withChanges(
          found,
          waiting.map((entry) => entry.payload),
        )
      : null
    failure.value = found ? '' : 'beds.notStored'
  } catch (error) {
    if (turn !== loads) return
    if (unanswered(error)) stale.value = true
    failure.value = errorKey(error)
  }
}

async function save(change: BedChange) {
  const done = await outbox.run({ bedId: changing.value!.bed.id, ...change })
  if (done !== undefined) return null
  return `offline.blocked.${outbox.blockedReason.value ?? 'NEEDS_CONNECTION'}`
}
async function closed() {
  changing.value = null
  await load()
}

// A request counts as use of the session, so a locked board asks for nothing and the server can end it.
usePolling(load, () => auth.locked)
// The connection changed, the store was opened, or the server's board arrived after an upload.
watch([offline, store.allowed, pulledPages], () => {
  if (!auth.locked) void load()
})
</script>

<template>
  <h1 class="text-h4 mb-4">{{ t('beds.title') }}</h1>
  <v-alert v-if="cutOff" type="warning" class="mb-4" data-test="offline">
    {{ t(somethingWritable ? 'beds.offlineMain' : 'beds.offline') }}
    <span v-if="board" data-test="as-of">{{
      t('beds.asOf', { time: formatDateTime(board.asOf, lang) })
    }}</span>
  </v-alert>
  <v-alert
    v-if="othersWaiting && somethingWritable"
    type="warning"
    class="mb-4"
    data-test="others-waiting"
    >{{ t('beds.othersWaiting') }}</v-alert
  >
  <v-alert v-if="failure" type="error" class="mb-4" data-test="error">{{ t(failure) }}</v-alert>
  <RefusedChanges :types="[BED_STATE]" :what="tried" @found="load" />

  <template v-if="board">
    <p v-if="!board.wards.length" data-test="empty">{{ t('beds.empty') }}</p>
    <v-row v-else class="mb-2">
      <v-col
        v-for="[key, value] in [
          ['occupied', `${formatNumber(shown.occupiedPercent, lang)}%`],
          ['freePaying', formatNumber(shown.freePaying, lang)],
          ['freeNonPaying', formatNumber(shown.freeNonPaying, lang)],
          ['cleaning', formatNumber(shown.cleaning, lang)],
        ]"
        :key="key"
        cols="6"
        md="3"
      >
        <v-card class="pa-3" :data-test="`figure-${key}`">
          <div>{{ t(`beds.figure.${key}`) }}</div>
          <div class="text-h5">{{ value }}</div>
        </v-card>
      </v-col>
    </v-row>

    <section v-for="ward in board.wards" :key="ward.code" class="mb-6" data-test="ward">
      <div class="d-flex flex-wrap align-center ga-2 mb-2">
        <h2 class="text-h6">{{ ward.name }}</h2>
        <v-chip size="small">{{ t(`beds.kind.${ward.wardType}`) }}</v-chip>
        <v-chip v-if="ward.sexCode" size="small">{{ sexOf(ward.sexCode) }}</v-chip>
        <v-chip v-if="isMainOf(ward.code)" size="small" color="info">{{
          t('beds.mainComputer')
        }}</v-chip>
      </div>
      <v-row>
        <v-col v-for="bed in ward.beds" :key="bed.id" cols="12" sm="6" md="4" lg="3">
          <v-card variant="outlined" class="pa-3 h-100" :data-test="`bed-${bed.id}`">
            <div class="d-flex flex-wrap align-center ga-2">
              <strong>{{ nameOf(ward, bed) }}</strong>
              <v-chip size="small" :color="COLOURS[bed.state]" data-test="bed-state">{{
                t(`beds.state.${bed.state}`)
              }}</v-chip>
              <v-chip v-if="ward.wardType === 'PAYING'" size="small">{{
                t(bed.airConditioned ? 'beds.ac' : 'beds.nonAc')
              }}</v-chip>
              <v-chip v-if="bed.waiting" size="small" color="warning" data-test="bed-waiting">{{
                t('mySessions.waiting')
              }}</v-chip>
            </div>
            <template v-if="bed.patient">
              <div>{{ bed.patient.name }} ({{ bed.patient.pid }})</div>
              <div>
                {{
                  bed.patient.days === null
                    ? t('beds.day', { day: formatNumber(bed.patient.day, lang) })
                    : t('beds.dayOf', {
                        day: formatNumber(bed.patient.day, lang),
                        days: formatNumber(bed.patient.days, lang),
                      })
                }}
              </div>
            </template>
            <div v-if="bed.reason">{{ bed.reason }}</div>
            <v-btn
              v-if="writable(ward) && BY_HAND[bed.state].length"
              size="small"
              class="mt-2"
              :aria-label="t('beds.changeNamed', { name: nameOf(ward, bed) })"
              :data-test="`change-${bed.id}`"
              @click="changing = { ward, bed }"
              >{{ t('treatmentPlans.change') }}</v-btn
            >
          </v-card>
        </v-col>
      </v-row>
    </section>
  </template>
  <BedStateDialog
    v-if="changing"
    :name="nameOf(changing.ward, changing.bed)"
    :from="changing.bed.state"
    :choices="BY_HAND[changing.bed.state]"
    :seen="changing.bed.mark"
    :save="save"
    @close="closed"
    @saved="closed"
  />
</template>
