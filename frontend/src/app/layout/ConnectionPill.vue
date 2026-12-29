<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { useDisplay } from 'vuetify'
import { isLocaleCode } from '../../core/i18n'
import { formatNumber } from '../../core/i18n/formats'
import { localStatus } from '../../core/offline/localStatus'
import { uploadState } from '../../core/offline/uploader'
import { useOnline } from '../../core/useOnline'

const { t, locale } = useI18n()
const online = useOnline()
// Below this width the full phrase, longest in Tamil, would squeeze the patient search away.
const { smAndDown: narrow } = useDisplay()

const state = computed(() => {
  const count = formatNumber(localStatus.pending, isLocaleCode(locale.value) ? locale.value : 'en')
  const waiting = localStatus.pending > 0
  const counted = (word: 'online' | 'offline') => {
    const full = t(`shell.${word}Waiting`, { count })
    const short = `${t(`shell.${word}`)} \u00b7 ${count}`
    return { color: 'warning', text: narrow.value ? short : full, full }
  }
  if (!online.value) {
    return waiting ? counted('offline') : { color: 'warning', text: t('shell.offline') }
  }
  if (uploadState.status === 'uploading') return { color: 'info', text: t('shell.uploading') }
  if (uploadState.status === 'attention') return { color: 'error', text: t('shell.attention') }
  return waiting ? counted('online') : { color: 'success', text: t('shell.online') }
})
</script>

<template>
  <v-chip
    :color="state.color"
    :aria-label="'full' in state ? state.full : undefined"
    :title="'full' in state ? state.full : undefined"
    size="small"
    variant="flat"
    class="connection-pill"
  >
    {{ state.text }}
  </v-chip>
</template>
