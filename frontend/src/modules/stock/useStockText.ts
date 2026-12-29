import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { isLocaleCode, type LocaleCode } from '../../core/i18n'
import { formatDate, formatDateTime, formatNumber } from '../../core/i18n/formats'
import type { ReferenceDataApi } from '../reference-data/api'
import { labelFor } from '../reference-data/labels'
import { useReferenceList } from '../reference-data/useReferenceList'

/** How both stock screens write names, units, dates and quantities in the chosen language. */
export function useStockText(refApi?: ReferenceDataApi) {
  const { locale } = useI18n()
  const code = computed<LocaleCode>(() => (isLocaleCode(locale.value) ? locale.value : 'en'))
  const units = useReferenceList('stock_unit', refApi)

  return {
    name: (item: { nameEn: string; nameSi: string | null; nameTa: string | null }) =>
      labelFor({ en: item.nameEn, si: item.nameSi, ta: item.nameTa }, code.value),
    unit: (value: string) =>
      units.options.value.find((option) => option.value === value)?.title ?? value,
    number: (value: number) => formatNumber(value, code.value),
    date: (value: string) => formatDate(value, code.value),
    dateTime: (value: string) => formatDateTime(value, code.value),
  }
}
