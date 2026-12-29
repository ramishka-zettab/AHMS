import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { getRecord } from '../../core/offline/localStore'
import { createReferenceDataApi, type ReferenceDataApi } from './api'
import { toOptions } from './labels'
import type { LocaleCode, RefItem, RefSnapshot } from './types'

/** The list as last pulled to this computer (AHMS-256). Nothing when the local store is closed or has none. */
async function pulledItems(key: string): Promise<RefItem[] | undefined> {
  try {
    const snapshot = await getRecord<RefSnapshot>('snapshot', 'referenceData')
    return snapshot?.lists.find((list) => list.key === key)?.items
  } catch {
    return undefined
  }
}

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
      const pulled = await pulledItems(key)
      if (pulled) items.value = pulled
      else failed.value = true
    } finally {
      loading.value = false
    }
  }

  onMounted(load)
  const options = computed(() => toOptions(items.value, locale.value as LocaleCode))
  return { items, options, loading, failed, reload: load }
}
