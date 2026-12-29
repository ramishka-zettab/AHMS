<script setup lang="ts">
import { ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useOnline } from '../../core/useOnline'

// A screen that only works with the server (Q3). It is not opened while offline; one already open is
// hidden, not destroyed, so what was typed is still there when the connection is back.
const { t } = useI18n()
const online = useOnline()
const opened = ref(online.value)
watch(online, (value) => {
  if (value) opened.value = true
})
</script>

<template>
  <v-alert
    v-if="!online"
    type="warning"
    :title="t('shell.needsConnection')"
    :text="t('shell.needsConnectionText')"
    data-test="needs-connection"
  />
  <div v-if="opened" v-show="online">
    <slot />
  </div>
</template>
