<script setup lang="ts">
import { useI18n } from 'vue-i18n'

// Previous and next for one paged list. `name` keeps the buttons of different lists apart.
defineProps<{ page: number; totalPages: number; name: string }>()
const emit = defineEmits<{ go: [page: number] }>()
const { t } = useI18n()
</script>

<template>
  <div v-if="totalPages > 1" class="d-flex flex-wrap ga-2 mt-2">
    <v-btn
      variant="text"
      :disabled="page === 0"
      :data-test="`${name}-previous`"
      @click="emit('go', page - 1)"
      >{{ t('stock.previous') }}</v-btn
    >
    <v-btn
      variant="text"
      :disabled="page >= totalPages - 1"
      :data-test="`${name}-next`"
      @click="emit('go', page + 1)"
      >{{ t('stock.next') }}</v-btn
    >
  </div>
</template>
