<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { isLocaleCode } from '../../core/i18n'
import { formatNumber } from '../../core/i18n/formats'
import { localStatus } from '../../core/offline/localStatus'
import { uploadState } from '../../core/offline/uploader'
import { useOnline } from '../../core/useOnline'

const { t, locale } = useI18n()
const online = useOnline()

const state = computed(() => {
  const count = formatNumber(localStatus.pending, isLocaleCode(locale.value) ? locale.value : 'en')
  const waiting = localStatus.pending > 0
  if (!online.value) {
    return {
      color: 'warning',
      text: waiting ? t('shell.offlineWaiting', { count }) : t('shell.offline'),
    }
  }
  if (uploadState.status === 'uploading') return { color: 'info', text: t('shell.uploading') }
  if (uploadState.status === 'attention') return { color: 'error', text: t('shell.attention') }
  return waiting
    ? { color: 'warning', text: t('shell.onlineWaiting', { count }) }
    : { color: 'success', text: t('shell.online') }
})
</script>

<template>
  <v-chip :color="state.color" size="small" variant="flat" class="connection-pill">
    {{ state.text }}
  </v-chip>
</template>
