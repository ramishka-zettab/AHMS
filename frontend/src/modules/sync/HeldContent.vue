<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import type { LocaleCode } from '../../core/i18n'
import { formatDate } from '../../core/i18n/formats'
import { createReferenceDataApi, type ReferenceDataApi } from '../reference-data/api'
import { labelFor } from '../reference-data/labels'
import { useReferenceList } from '../reference-data/useReferenceList'

/**
 * What a held entry holds, one line per value. The content is unverified, so it may have any shape: a value this screen
 * does not know is shown under its own name rather than left out, because the reviewer approves all of it.
 */
const props = defineProps<{ payload: unknown; referenceApi?: ReferenceDataApi }>()
const { t, locale } = useI18n()

const refApi = props.referenceApi ?? createReferenceDataApi()
const lists = {
  title: useReferenceList('title', refApi),
  gender: useReferenceList('gender', refApi),
  referral: useReferenceList('referral_source', refApi),
  city: useReferenceList('city', refApi),
  relationship: useReferenceList('relationship', refApi),
  allergyType: useReferenceList('allergy_type', refApi),
  severity: useReferenceList('allergy_severity', refApi),
}

type Kind =
  | { list: keyof typeof lists }
  /** A fixed code, translated by `<prefix>.<code>`. */
  | { codes: string; known: string[] }
  | { date: true }
interface Field {
  label: string
  kind?: Kind
}

const patientType = {
  codes: 'registration.patientType',
  known: ['PAYING', 'NON_PAYING'],
}
const field = (name: string, kind?: Kind): Field => ({ label: `registration.field.${name}`, kind })

const contact = (parent: string): [string, Field][] => [
  [`${parent}.emergencyContact.name`, field('contactName')],
  [
    `${parent}.emergencyContact.relationshipCode`,
    field('relationshipCode', { list: 'relationship' }),
  ],
  [`${parent}.emergencyContact.phone`, field('contactPhone')],
]

/** By the exact place in the content, with list positions taken out. */
const KNOWN = new Map<string, Field>([
  ['tempNumber', { label: 'held.field.tempNumber' }],
  ['quick', { label: 'held.field.quick' }],
  ['pid', { label: 'held.field.pid' }],
  ['doctorId', { label: 'held.field.doctorId' }],
  ['tokenNo', { label: 'held.field.tokenNo' }],
  ['visitType', { label: 'held.field.visitType', kind: patientType }],
  ['reason', { label: 'walkIn.reason' }],
  ['complaint', { label: 'held.field.complaint' }],
  ['registration.titleCode', field('titleCode', { list: 'title' })],
  ['registration.firstName', field('firstName')],
  ['registration.lastName', field('lastName')],
  ['registration.sexCode', field('sexCode', { list: 'gender' })],
  ['registration.dateOfBirth', field('dateOfBirth', { date: true })],
  ['registration.ageYears', field('ageYears')],
  ['registration.nic', field('nic')],
  [
    'registration.language',
    field('language', { codes: 'registration.language', known: ['EN', 'SI', 'TA'] }),
  ],
  ['registration.patientType', field('patientType', patientType)],
  ['registration.referredByCode', field('referredByCode', { list: 'referral' })],
  ['registration.mobile', field('mobile')],
  ['registration.otherPhone', field('otherPhone')],
  ['registration.email', field('email')],
  ['registration.address', field('address')],
  ['registration.cityCode', field('cityCode', { list: 'city' })],
  ['registration.emergencyContact', { label: 'clashes.field.emergencyName' }],
  ...contact('registration'),
  [
    'registration.allergyStatus',
    field('allergyStatus', { codes: 'registration.allergy', known: ['NONE_KNOWN', 'RECORDED'] }),
  ],
  ['registration.allergies.substance', field('substance')],
  ['registration.allergies.allergyTypeCode', field('allergyTypeCode', { list: 'allergyType' })],
  ['registration.allergies.severityCode', field('severityCode', { list: 'severity' })],
  ['registration.allergies.reaction', field('reaction')],
  ['registration.privacyNotice.signed', field('signed')],
  [
    'registration.privacyNotice.signedBy',
    field('signedBy', {
      codes: 'registration.signer',
      known: ['PATIENT', 'GUARDIAN', 'NEXT_OF_KIN'],
    }),
  ],
  ['registration.privacyNotice.guardianName', field('guardianName')],
  [
    'registration.privacyNotice.guardianRelationshipCode',
    field('guardianRelationshipCode', { list: 'relationship' }),
  ],
  ['registration.privacyNotice.noticeVersion', { label: 'held.field.noticeVersion' }],
  ['registration.privacyNotice.photoConsent', field('photoConsent')],
  ['registration.privacyNotice.researchConsent', field('researchConsent')],
  ['details.version', { label: 'held.field.version' }],
  ['details.mobile', field('mobile')],
  ['details.email', field('email')],
  ['details.address', field('address')],
  ['details.cityCode', field('cityCode', { list: 'city' })],
  ['details.patientType', field('patientType', patientType)],
  ['details.emergencyContact', { label: 'clashes.field.emergencyName' }],
  ...contact('details'),
])

interface Line {
  path: string
  /** The place with list positions taken out; null when a name in it could pass for another place. */
  key: string | null
  position: number | null
  value: unknown
}

function lines(
  value: unknown,
  path = '',
  key: string | null = '',
  position: number | null = null,
): Line[] {
  if (value !== null && typeof value === 'object') {
    const inner = Array.isArray(value)
      ? value.flatMap((item, i) => lines(item, `${path}[${i + 1}]`, key, i + 1))
      : Object.entries(value).flatMap(([name, item]) => {
          const place = key === null || /[.[]/.test(name) ? null : key ? `${key}.${name}` : name
          return lines(item, path ? `${path}.${name}` : name, place, position)
        })
    // An empty list holds nothing to approve.
    if (inner.length || Array.isArray(value)) return inner
    return [{ path, key, position, value: null }]
  }
  return [{ path, key, position, value }]
}

function text(value: unknown, kind: Kind | undefined): string {
  if (value === null || value === '') return t('clashes.blank')
  if (typeof value === 'boolean') return t(value ? 'held.yes' : 'held.no')
  const raw = String(value)
  if (!kind) return raw
  const language = locale.value as LocaleCode
  if ('list' in kind) {
    const item = lists[kind.list].items.value.find((i) => i.code === raw)
    return item ? labelFor(item.labels, language) : raw
  }
  if ('codes' in kind) return kind.known.includes(raw) ? t(`${kind.codes}.${raw}`) : raw
  return /^\d{4}-\d{2}-\d{2}$/.test(raw) && !Number.isNaN(Date.parse(raw))
    ? formatDate(raw, language)
    : raw
}

const rows = computed(() =>
  lines(props.payload).map(({ path, key, position, value }) => {
    const known = key === null ? undefined : KNOWN.get(key)
    const name = known ? t(known.label) : path
    return {
      label: known && position !== null ? `${name} (${position})` : name,
      value: text(value, known?.kind),
    }
  }),
)
</script>

<template>
  <v-table density="compact" data-test="held-content">
    <tbody>
      <tr v-for="(row, i) in rows" :key="i">
        <th scope="row">{{ row.label }}</th>
        <td style="white-space: pre-wrap; overflow-wrap: anywhere">{{ row.value }}</td>
      </tr>
    </tbody>
  </v-table>
</template>
