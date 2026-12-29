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

/** `full` is set when `text` is its short form. */
const state = computed((): { color: string; text: string; full?: string } => {
  const count = formatNumber(localStatus.pending, isLocaleCode(locale.value) ? locale.value : 'en')
  const waiting = localStatus.pending > 0
  const shorten = (color: string, full: string, short: string) =>
    narrow.value ? { color, text: short, full } : { color, text: full }
  const counted = (word: 'online' | 'offline') =>
    shorten(
      'warning',
      t(`shell.${word}Waiting`, { count }),
      `${t(`shell.${word}`)} \u00b7 ${count}`,
    )
  if (!online.value) {
    return waiting ? counted('offline') : { color: 'warning', text: t('shell.offline') }
  }
  if (uploadState.status === 'uploading') return { color: 'info', text: t('shell.uploading') }
  if (uploadState.status === 'attention') {
    return shorten('error', t('shell.attention'), t('shell.attentionShort'))
  }
  return waiting ? counted('online') : { color: 'success', text: t('shell.online') }
})
</script>

<template>
  <v-chip
    :color="state.color"
    :title="state.full"
    size="small"
    variant="flat"
    class="connection-pill"
  >
    <template v-if="state.full">
      <span aria-hidden="true">{{ state.text }}</span>
      <span class="d-sr-only">{{ state.full }}</span>
    </template>
    <template v-else>{{ state.text }}</template>
  </v-chip>
</template>
