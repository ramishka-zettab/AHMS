<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'
import { useDisplay } from 'vuetify'
import { useAuthStore } from '../../core/auth/authStore'
import { searchTerm } from '../../modules/patients/searchTerm'

const { t } = useI18n()
const router = useRouter()
const auth = useAuthStore()
const allowed = computed(() => auth.has('patient.view'))
const text = ref('')
// The full sentence fits no search box here, and below this width not even the list of what can be searched.
const { lgAndUp: wide } = useDisplay()

/** The text is handed over in memory, never in the address. */
function search() {
  searchTerm.value = text.value.trim()
  text.value = ''
  void router.push({ name: 'patients' })
}
</script>

<template>
  <v-text-field
    v-model="text"
    class="global-search"
    :placeholder="t(wide ? 'shell.searchHint' : 'shell.searchShort')"
    :aria-label="t('shell.search')"
    :disabled="!allowed"
    density="compact"
    variant="outlined"
    hide-details
    max-width="360"
    @keyup.enter="search"
  />
</template>
