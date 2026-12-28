<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { formatDateTime } from '../../core/i18n/formats'
import type { QueueTicket } from './types'

// A slip for a small receipt printer. Every language is on the one slip; no patient data is.
defineProps<{ ticket: QueueTicket }>()
defineEmits<{ close: [] }>()
const { t } = useI18n()
const auth = useAuthStore()
const LOCALES = ['en', 'si', 'ta'] as const
const printTicket = () => window.print()
</script>

<template>
  <Teleport to="body">
    <!-- Hidden while locked, or it would lie over the lock screen. -->
    <div v-if="!auth.locked" class="token-ticket">
      <div class="token-ticket__slip">
        <p v-for="locale in LOCALES" :key="locale" :lang="locale">
          {{ t('queue.ticket.token', {}, { locale }) }}
        </p>
        <p class="token-ticket__number">{{ ticket.tokenNo }}</p>
        <template v-if="ticket.room">
          <p v-for="locale in LOCALES" :key="locale" :lang="locale">
            {{ t('queue.ticket.room', { room: ticket.room }, { locale }) }}
          </p>
        </template>
        <p>{{ formatDateTime(ticket.issuedAt, 'en') }}</p>
      </div>
      <div class="token-ticket__actions">
        <v-btn color="primary" data-test="print" @click="printTicket">{{
          t('queue.ticket.print')
        }}</v-btn>
        <v-btn variant="text" data-test="close-ticket" @click="$emit('close')">{{
          t('queue.ticket.close')
        }}</v-btn>
      </div>
    </div>
  </Teleport>
</template>

<style>
.token-ticket {
  position: fixed;
  inset: 0;
  z-index: 3000;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 16px;
  background: rgb(0 0 0 / 60%);
}

.token-ticket__slip {
  width: 72mm;
  padding: 4mm;
  background: #fff;
  color: #000;
  text-align: center;
}

.token-ticket__number {
  font-size: 48px;
  font-weight: 700;
  line-height: 1.2;
}

.token-ticket__actions {
  display: flex;
  gap: 8px;
  padding: 8px;
  border-radius: 8px;
  background: #fff;
}

/* Only the slip is printed. */
@page token-ticket {
  size: 80mm 100mm;
  margin: 0;
}

@media print {
  body:has(> .token-ticket) > :not(.token-ticket) {
    display: none !important;
  }

  .token-ticket {
    page: token-ticket;
    position: static;
    display: block;
    background: none;
  }

  .token-ticket__actions {
    display: none;
  }
}
</style>
