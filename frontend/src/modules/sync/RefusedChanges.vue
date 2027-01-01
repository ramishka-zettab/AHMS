<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import type { LocaleCode } from '../../core/i18n'
import { formatDateTime } from '../../core/i18n/formats'
import { localStatus } from '../../core/offline/localStatus'
import { noteEntry, refusedEntries, type Entry } from '../../core/offline/outbox'
import { openUserId } from '../../core/offline/vault'

/**
 * What the signed-in user saved on this computer and the server then refused, on the screen where they did it, because
 * not everyone may open the sync screen. Each stays until they say they have seen it; the entry itself is kept.
 */
const props = defineProps<{
  types: string[]
  /** What was tried, and on what. */
  what: (type: string, payload: never) => string
}>()
/** There is one that was not shown before. */
const emit = defineEmits<{ found: [] }>()
const { t, te, locale } = useI18n()
const lang = computed(() => locale.value as LocaleCode)

const entries = ref<Entry[]>([])
/** Counts loads; an answer to an older one is dropped. */
let loads = 0

async function load() {
  const turn = ++loads
  // The entries are encrypted: without an open store there is nothing to read.
  const found = openUserId.value ? await refusedEntries(props.types).catch(() => []) : []
  if (turn !== loads) return
  const fresh = found.some((entry) => !entries.value.some((shown) => shown.seq === entry.seq))
  entries.value = found
  if (fresh) emit('found')
}

const why = (code = '') =>
  te(`refused.why.${code}`) ? t(`refused.why.${code}`) : t('refused.why.other', { code })

async function seen(seq: number) {
  await noteEntry(seq, { seen: true })
  await load()
}

watch([() => localStatus.entries, openUserId], load)
onMounted(load)
</script>

<template>
  <v-alert v-for="entry in entries" :key="entry.seq" type="error" class="mb-4" data-test="refused">
    <strong>{{ t('refused.title') }}</strong>
    <div>{{ props.what(entry.type, JSON.parse(entry.payload!) as never) }}</div>
    <div>{{ why(entry.code) }}</div>
    <div>{{ t('refused.savedAt', { time: formatDateTime(entry.eventAt, lang) }) }}</div>
    <v-btn class="mt-2" size="small" data-test="refused-seen" @click="seen(entry.seq)">{{
      t('refused.seen')
    }}</v-btn>
  </v-alert>
</template>
