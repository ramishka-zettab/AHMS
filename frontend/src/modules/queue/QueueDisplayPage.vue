<script setup lang="ts">
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { ApiRequestError } from '../../core/http/apiError'
import { createQueueApi, type QueueApi } from './api'
import type { DisplayRoom } from './types'
import { usePolling } from './usePolling'

// The waiting-room TV. It stays on without idle locking, so the session is locked as it opens: the server then lets
// it read this screen and nothing else, and going back to any other screen asks for the password. Only token
// numbers are shown.
const props = defineProps<{ api?: QueueApi }>()
const api = props.api ?? createQueueApi()
const { t } = useI18n()
const auth = useAuthStore()
auth.lock(true)

const rooms = ref<DisplayRoom[]>([])
const stale = ref(false)

usePolling(async () => {
  try {
    rooms.value = await api.display()
    stale.value = false
  } catch (error) {
    stale.value = true
    // This screen has no lock overlay to sign in from again. A session the idle lock already holds cannot read
    // the queue either.
    if (auth.refused) auth.clear()
    else if (auth.lockState === 'LOCKED') void auth.logout()
    // An offline session holds no token: a server that answers again can only be read after a new sign-in.
    else if (auth.offline && error instanceof ApiRequestError && error.status === 401) {
      void auth.logout()
    }
  }
})

const roomName = (room: DisplayRoom) =>
  room.room
    ? t('queue.room', { room: room.room })
    : (room.title ?? t('queue.doctor', { id: room.doctorId }))
</script>

<template>
  <div class="pa-8">
    <v-alert v-if="stale" type="warning" class="mb-4" data-test="stale">{{
      t('queue.stale')
    }}</v-alert>
    <p v-if="rooms.length === 0" class="text-h4">{{ t('queue.empty') }}</p>
    <v-row>
      <v-col v-for="room in rooms" :key="room.doctorId" cols="12" md="6" lg="4">
        <v-card class="pa-6 text-center" :data-test="`room-${room.doctorId}`">
          <p class="text-h4">{{ roomName(room) }}</p>
          <p class="text-h1 font-weight-bold my-4">{{ room.current ?? '—' }}</p>
          <p class="text-h6">{{ t('queue.next') }}</p>
          <p class="text-h4 d-flex flex-wrap justify-center ga-6">
            <span v-for="token in room.next" :key="token" class="text-no-wrap">{{ token }}</span>
          </p>
        </v-card>
      </v-col>
    </v-row>
  </div>
</template>
