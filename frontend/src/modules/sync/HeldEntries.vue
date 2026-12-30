<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { ApiRequestError, NETWORK_ERROR } from '../../core/http/apiError'
import type { LocaleCode } from '../../core/i18n'
import { formatDateTime } from '../../core/i18n/formats'
import type { DoctorsApi } from '../opd/doctorsApi'
import type { ReferenceDataApi } from '../reference-data/api'
import HeldContent from './HeldContent.vue'
import {
  HELD_PAGE_SIZE,
  createHeldApi,
  type HeldApi,
  type HeldDetail,
  type HeldEntry,
} from './heldApi'

/**
 * Offline entries waiting for an administrator's approval (AHMS-273). The list holds no content; the server audits every
 * opening, so an entry is read only when the person presses Open.
 */
const props = defineProps<{
  api?: HeldApi
  referenceApi?: ReferenceDataApi
  doctorsApi?: DoctorsApi
}>()
/** An entry was approved or refused; an approval may have added a clash. */
const emit = defineEmits<{ decided: [] }>()
const api = props.api ?? createHeldApi()
const { t, te, locale } = useI18n()

type Action = 'approve' | 'refuse'

/** False until the server has shown that this user may review: a limited grant sees nothing. */
const shown = ref(false)
const rows = ref<HeldEntry[]>([])
/** Whether the last read of the list worked: only then does an empty one mean nothing is waiting. */
const listRead = ref(false)
const pageIndex = ref(0)
const totalPages = ref(0)
const detail = ref<HeldDetail | null>(null)
const confirming = ref<Action | null>(null)
const outcome = ref<{ type: 'success' | 'warning'; lines: string[] } | null>(null)
const error = ref<string | null>(null)
const busy = ref(false)

/** Counts every load and every opening; an answer for an older request is dropped. */
let loadSeq = 0
let openSeq = 0

const when = (value: string | null) =>
  value ? formatDateTime(value, locale.value as LocaleCode) : '—'
const changeName = (type: string) => {
  const key = `syncStatus.changeType.${type.replace('.', '_')}`
  return te(key) ? t(key) : type
}
const author = (entry: HeldEntry) => entry.authorName ?? entry.authorId
const sender = (entry: HeldEntry) => entry.senderName ?? entry.senderId

function flags(entry: HeldEntry): string[] {
  const found: string[] = []
  if (entry.related.length) found.push(t('held.related', { entries: entry.related.join(', ') }))
  if (entry.alreadySettled) found.push(t('held.settled'))
  if (!entry.mayDecide) found.push(t('held.notYours'))
  return found
}

const isGone = (e: unknown) => e instanceof ApiRequestError && [404, 409].includes(e.status)

function errorText(e: unknown): string {
  if (!(e instanceof ApiRequestError)) return t('error.unknown')
  if (e.status === 403) return t('held.forbidden')
  if (isGone(e)) return t('held.gone')
  return t(e.apiError.code === NETWORK_ERROR.code ? 'error.network' : 'error.unknown')
}

async function load(): Promise<void> {
  const seq = ++loadSeq
  try {
    const result = await api.list(pageIndex.value, HELD_PAGE_SIZE)
    if (seq !== loadSeq) return
    shown.value = true
    // The last entry of the last page was decided.
    if (pageIndex.value > 0 && pageIndex.value >= result.totalPages) {
      pageIndex.value = Math.max(result.totalPages - 1, 0)
      return load()
    }
    rows.value = result.items
    listRead.value = true
    totalPages.value = result.totalPages
  } catch (e) {
    if (seq !== loadSeq) return
    if (e instanceof ApiRequestError && e.status === 403) {
      shown.value = false
      return
    }
    shown.value = true
    rows.value = []
    listRead.value = false
    error.value = errorText(e)
  }
}

function close() {
  openSeq++
  detail.value = null
  confirming.value = null
}

function clearMessages() {
  error.value = null
  outcome.value = null
}

async function open(id: number) {
  close()
  clearMessages()
  const seq = openSeq
  try {
    const result = await api.get(id)
    if (seq !== openSeq) return
    detail.value = result
  } catch (e) {
    if (seq !== openSeq) return
    error.value = errorText(e)
    if (isGone(e)) await load()
  }
}

function changePage(delta: number) {
  pageIndex.value += delta
  close()
  clearMessages()
  void load()
}

const reason = (code: string) =>
  te(`held.reason.${code}`) ? t(`held.reason.${code}`) : t('held.reason.other', { code })

async function decide() {
  const action = confirming.value
  const current = detail.value
  if (busy.value || !action || !current) return
  const id = current.entry.id
  busy.value = true
  clearMessages()
  try {
    const result = await api[action](id)
    confirming.value = null
    if (result.status === 'OPEN') {
      outcome.value = {
        type: 'warning',
        lines: [t('held.stillOpen'), reason(result.code ?? '')],
      }
      await load()
      // What the list now says about the entry, without opening (and auditing) it again.
      const fresh = rows.value.find((row) => row.id === id)
      if (fresh && detail.value?.entry.id === id) detail.value = { ...detail.value, entry: fresh }
      return
    }
    const key = result.status === 'REFUSED' ? 'refused' : result.code ? 'approvedClash' : 'approved'
    outcome.value = {
      type: key === 'approvedClash' ? 'warning' : 'success',
      lines: [t(`held.${key}`, { id })],
    }
    close()
    emit('decided')
    await load()
  } catch (e) {
    confirming.value = null
    error.value = errorText(e)
    if (isGone(e)) {
      close()
      await load()
    }
  } finally {
    busy.value = false
  }
}

onMounted(load)
</script>

<template>
  <v-card v-if="shown" class="pa-4 mt-6" data-test="held">
    <h2 class="text-h6 mb-2">{{ t('held.title') }}</h2>
    <p class="mb-2">{{ t('held.intro') }}</p>
    <v-alert type="warning" variant="tonal" class="mb-4" data-test="held-unverified">{{
      t('held.unverified')
    }}</v-alert>

    <p v-if="listRead && rows.length === 0" class="mb-2" data-test="held-empty">
      {{ t('held.empty') }}
    </p>
    <template v-if="rows.length">
      <p class="text-caption mb-2">{{ t('held.openNote') }}</p>
      <v-table density="compact" class="mb-4" data-test="held-list">
        <thead>
          <tr>
            <th scope="col">{{ t('held.entry') }}</th>
            <th scope="col">{{ t('clashes.computer') }}</th>
            <th scope="col">{{ t('syncStatus.number') }}</th>
            <th scope="col">{{ t('syncStatus.change') }}</th>
            <th scope="col">{{ t('held.author') }}</th>
            <th scope="col">{{ t('held.sender') }}</th>
            <th scope="col">{{ t('held.received') }}</th>
            <th scope="col" />
          </tr>
        </thead>
        <tbody>
          <tr
            v-for="row in rows"
            :key="row.id"
            :class="{ 'bg-amber-lighten-5': row.related.length || row.alreadySettled }"
            :data-test="`held-row-${row.id}`"
          >
            <td>{{ row.id }}</td>
            <td>{{ row.deviceId }}</td>
            <td>{{ row.seq }}</td>
            <td>
              {{ changeName(row.changeType) }}
              <div v-for="flag in flags(row)" :key="flag" class="text-caption font-weight-bold">
                {{ flag }}
              </div>
            </td>
            <td>{{ author(row) }}</td>
            <td>{{ sender(row) }}</td>
            <td>{{ when(row.receivedAt) }}</td>
            <td>
              <v-btn
                v-if="row.mayDecide"
                size="small"
                variant="outlined"
                :disabled="busy"
                :aria-label="`${t('held.open')} ${row.id}`"
                :data-test="`held-open-${row.id}`"
                @click="open(row.id)"
                >{{ t('held.open') }}</v-btn
              >
            </td>
          </tr>
        </tbody>
      </v-table>
    </template>
    <div v-if="totalPages > 1" class="mb-4">
      <v-btn
        size="small"
        variant="text"
        :disabled="busy || pageIndex === 0"
        data-test="held-prev"
        @click="changePage(-1)"
        >{{ t('clashes.previous') }}</v-btn
      >
      <span class="mx-2">{{ pageIndex + 1 }} / {{ totalPages }}</span>
      <v-btn
        size="small"
        variant="text"
        :disabled="busy || pageIndex + 1 >= totalPages"
        data-test="held-next"
        @click="changePage(1)"
        >{{ t('clashes.next') }}</v-btn
      >
    </div>

    <v-alert v-if="error" type="error" class="mb-4" data-test="held-error">{{ error }}</v-alert>
    <v-alert v-if="outcome" :type="outcome.type" class="mb-4" data-test="held-outcome">
      <p v-for="line in outcome.lines" :key="line">{{ line }}</p>
    </v-alert>

    <section v-if="detail" data-test="held-detail">
      <h3 class="text-subtitle-1 font-weight-bold mb-2">
        {{ t('held.detailTitle', { id: detail.entry.id }) }}
      </h3>
      <p>{{ changeName(detail.entry.changeType) }}</p>
      <p>{{ t('held.author') }}: {{ author(detail.entry) }}</p>
      <p>{{ t('held.sender') }}: {{ sender(detail.entry) }}</p>
      <p>{{ t('clashes.when') }}: {{ when(detail.entry.eventAt) }}</p>
      <p class="mb-2">{{ t('held.enteredAt') }}: {{ when(detail.entry.enteredAt) }}</p>
      <p v-for="flag in flags(detail.entry)" :key="flag" class="font-weight-bold mb-2">
        {{ flag }}
      </p>

      <p v-if="detail.cannotOpen" class="mb-4" data-test="held-cannot-open">
        {{ t('held.cannotOpen') }}
      </p>
      <HeldContent
        v-else
        :key="detail.entry.id"
        :change-type="detail.entry.changeType"
        :payload="detail.payload"
        :reference-api="referenceApi"
        :doctors-api="doctorsApi"
        class="mb-4"
      />

      <div
        v-if="confirming"
        role="alertdialog"
        aria-labelledby="held-question"
        data-test="held-confirm"
      >
        <p id="held-question" class="mb-2">
          {{
            confirming === 'approve'
              ? t('held.confirmApprove', { id: detail.entry.id, author: author(detail.entry) })
              : t('held.confirmRefuse', { id: detail.entry.id })
          }}
        </p>
        <v-btn
          :color="confirming === 'approve' ? 'primary' : 'error'"
          class="mr-2 mb-2"
          :disabled="busy"
          data-test="held-confirm-yes"
          @click="decide"
          >{{ t(confirming === 'approve' ? 'held.yesApprove' : 'held.yesRefuse') }}</v-btn
        >
        <v-btn
          variant="text"
          class="mb-2"
          :disabled="busy"
          data-test="held-cancel"
          @click="confirming = null"
          >{{ t('held.cancel') }}</v-btn
        >
      </div>
      <div v-else>
        <v-btn
          v-if="!detail.cannotOpen && !detail.entry.alreadySettled"
          color="primary"
          class="mr-2 mb-2"
          data-test="held-approve"
          @click="confirming = 'approve'"
          >{{ t('held.approve') }}</v-btn
        >
        <v-btn
          color="error"
          variant="outlined"
          class="mr-2 mb-2"
          data-test="held-refuse"
          @click="confirming = 'refuse'"
          >{{ t('held.refuse') }}</v-btn
        >
        <v-btn variant="text" class="mb-2" data-test="held-close" @click="close">{{
          t('held.close')
        }}</v-btn>
      </div>
    </section>
  </v-card>
</template>
