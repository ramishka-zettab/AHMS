<script setup lang="ts">
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { isLocaleCode } from '../../core/i18n'
import { formatDateTime } from '../../core/i18n/formats'
import { createQueueApi, type QueueApi } from './api'
import { checkInErrorKey, queueErrorKey } from './formatError'
import TokenTicket from './TokenTicket.vue'
import type { QueueBoard, QueueRoom, QueueTicket } from './types'
import { usePolling } from './usePolling'
import { useAuthStore } from '../../core/auth/authStore'
import { useOnline } from '../../core/useOnline'

const props = defineProps<{ api?: QueueApi }>()
const api = props.api ?? createQueueApi()
const { t, locale } = useI18n()
const online = useOnline()

const board = ref<QueueBoard | null>(null)
const ticket = ref<QueueTicket | null>(null)
const loadError = ref<string | null>(null)
const actionError = ref<string | null>(null)
const auth = useAuthStore()
const busy = ref(false)
/** Counts every load; an answer for an older request is dropped. */
let loadSeq = 0

async function load() {
  const seq = ++loadSeq
  try {
    const result = await api.board()
    if (seq !== loadSeq) return
    board.value = result
    loadError.value = null
  } catch (e) {
    if (seq === loadSeq) loadError.value = t(queueErrorKey(e))
  }
}

/** Runs one action, then reloads: also after a failure, since someone else may have moved the queue. */
async function act(action: () => Promise<unknown>, errorKey = queueErrorKey) {
  if (busy.value) return
  busy.value = true
  actionError.value = null
  try {
    await action()
  } catch (e) {
    actionError.value = t(errorKey(e))
  }
  await load()
  busy.value = false
}

/** The second click of a double-click would carry the new token and so call a second patient. */
function callNext(room: QueueRoom, event: MouseEvent) {
  if (event.detail > 1) return
  void act(() => api.callNext(room.doctorId, room.current?.tokenId ?? null))
}
const checkIn = (appointmentId: number) =>
  act(async () => (ticket.value = await api.checkIn(appointmentId)), checkInErrorKey)
const showTicket = (tokenId: number) => act(async () => (ticket.value = await api.ticket(tokenId)))

const roomName = (room: { room: string | null; title: string | null; doctorId: number }) =>
  room.room
    ? t('queue.room', { room: room.room })
    : (room.title ?? t('queue.doctor', { id: room.doctorId }))
const time = (value: string) =>
  formatDateTime(value, isLocaleCode(locale.value) ? locale.value : 'en')

// A request counts as use of the session, so a locked board asks for nothing and the server can end it.
usePolling(load, () => auth.locked)
</script>

<template>
  <div class="d-flex flex-wrap align-center ga-2 mb-4">
    <h1 class="text-h4">{{ t('queue.title') }}</h1>
    <v-spacer />
    <v-btn :to="{ name: 'queue-display' }" variant="outlined">{{ t('queue.openDisplay') }}</v-btn>
  </div>
  <v-alert v-if="!online" type="warning" class="mb-4" data-test="offline">{{
    t('queue.offline')
  }}</v-alert>
  <v-alert v-if="actionError || loadError" type="error" class="mb-4" data-test="error">{{
    actionError ?? loadError
  }}</v-alert>

  <p v-if="board && board.rooms.length === 0" data-test="empty">{{ t('queue.empty') }}</p>
  <v-card v-for="room in board?.rooms ?? []" :key="room.doctorId" class="mb-4">
    <v-card-title>{{ roomName(room) }}</v-card-title>
    <v-card-text>
      <p class="text-subtitle-2">{{ t('queue.current') }}</p>
      <p class="mb-2" :data-test="`current-${room.doctorId}`">
        <template v-if="room.current">
          <strong class="text-h5 mr-2">{{ room.current.tokenNo }}</strong>
          {{ room.current.patientName }} ({{ room.current.pid }})
          <v-btn
            size="small"
            variant="text"
            :disabled="busy"
            @click="showTicket(room.current.tokenId)"
            >{{ t('queue.ticket.show') }}</v-btn
          >
        </template>
        <template v-else>{{ t('queue.nobody') }}</template>
      </p>
      <v-btn
        color="primary"
        :disabled="busy || (!room.current && room.waiting.length === 0)"
        :data-test="`call-next-${room.doctorId}`"
        @click="callNext(room, $event)"
        >{{ t('queue.callNext') }}</v-btn
      >
      <v-table density="compact" class="mt-4" :data-test="`waiting-${room.doctorId}`">
        <thead>
          <tr>
            <th>{{ t('queue.token') }}</th>
            <th>{{ t('queue.patient') }}</th>
            <th>{{ t('queue.type') }}</th>
            <th />
          </tr>
        </thead>
        <tbody>
          <tr v-for="waiting in room.waiting" :key="waiting.tokenId">
            <td>
              <strong>{{ waiting.tokenNo }}</strong>
              <v-chip v-if="waiting.late" size="x-small" class="ml-2">{{ t('queue.late') }}</v-chip>
            </td>
            <td>{{ waiting.patientName }} ({{ waiting.pid }})</td>
            <td>{{ t(`queue.visitType.${waiting.visitType}`) }}</td>
            <td>
              <v-btn
                size="small"
                variant="text"
                :disabled="busy"
                @click="showTicket(waiting.tokenId)"
                >{{ t('queue.ticket.show') }}</v-btn
              >
            </td>
          </tr>
        </tbody>
      </v-table>
    </v-card-text>
  </v-card>

  <h2 class="text-h6 mb-2">{{ t('queue.booked') }}</h2>
  <p v-if="board && board.booked.length === 0">{{ t('queue.noneBooked') }}</p>
  <v-table v-else density="compact" data-test="booked">
    <tbody>
      <tr v-for="booked in board?.booked ?? []" :key="booked.appointmentId">
        <td>{{ time(booked.startsAt) }}</td>
        <td>{{ booked.patientName }} ({{ booked.pid }})</td>
        <td>{{ booked.room ? t('queue.room', { room: booked.room }) : '' }}</td>
        <td>
          <v-btn
            size="small"
            :disabled="busy"
            :data-test="`check-in-${booked.appointmentId}`"
            @click="checkIn(booked.appointmentId)"
            >{{ t('queue.checkIn') }}</v-btn
          >
        </td>
      </tr>
    </tbody>
  </v-table>

  <TokenTicket v-if="ticket" :ticket="ticket" @close="ticket = null" />
</template>
