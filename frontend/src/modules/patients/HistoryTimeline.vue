<script setup lang="ts">
import { useI18n } from 'vue-i18n'

// The events as label and value lines, the same on screen and on paper.
export interface TimelineItem {
  key: string
  when: string
  type: string
  reference: string | null
  lines: [string, string][]
}

defineProps<{ items: TimelineItem[] }>()
const { t } = useI18n()
</script>

<template>
  <p v-if="!items.length">{{ t('history.empty') }}</p>
  <ol v-else class="history-list">
    <li v-for="item in items" :key="item.key" class="history-item">
      <p>
        <strong>{{ item.type }}</strong> · {{ item.when }}
        <template v-if="item.reference"> · {{ item.reference }}</template>
      </p>
      <p v-for="[label, value] in item.lines" :key="label">{{ label }}: {{ value }}</p>
    </li>
  </ol>
</template>

<style>
.history-list {
  list-style: none;
  padding: 0;
}

.history-item {
  padding: 8px 0;
  border-bottom: 1px solid #ccc;
  break-inside: avoid;
}
</style>
