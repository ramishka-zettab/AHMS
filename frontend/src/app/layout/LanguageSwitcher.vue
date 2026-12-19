<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { LOCALES, isLocaleCode, setAppLocale } from '../../core/i18n'

const { t, locale } = useI18n()

const selected = computed({
  get: () => locale.value,
  set: (code: unknown) => {
    // The toggle can emit nothing when the active button is clicked again; ignore that.
    if (isLocaleCode(code)) setAppLocale(locale, code)
  },
})
</script>

<template>
  <v-btn-toggle
    v-model="selected"
    mandatory
    density="comfortable"
    variant="outlined"
    divided
    :aria-label="t('shell.language')"
  >
    <v-btn
      v-for="option in LOCALES"
      :key="option.code"
      :value="option.code"
      :data-locale="option.code"
    >
      {{ option.label }}
    </v-btn>
  </v-btn-toggle>
</template>
