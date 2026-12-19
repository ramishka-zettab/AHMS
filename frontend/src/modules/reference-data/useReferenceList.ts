import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { createReferenceDataApi, type ReferenceDataApi } from './api'
import { toOptions } from './labels'
import type { LocaleCode, RefItem } from './types'

/**
 * For a form field: loads one reference list and gives dropdown options labelled in the current language.
 * Later modules use this instead of writing their own lists.
 */
export function useReferenceList(key: string, api: ReferenceDataApi = createReferenceDataApi()) {
  const { locale } = useI18n()
  const items = ref<RefItem[]>([])
  const loading = ref(false)
  const failed = ref(false)

  async function load() {
    loading.value = true
    failed.value = false
    try {
      items.value = (await api.getList(key)).items
    } catch {
      failed.value = true
    } finally {
      loading.value = false
    }
  }

  onMounted(load)
  const options = computed(() => toOptions(items.value, locale.value as LocaleCode))
  return { options, loading, failed, reload: load }
}
