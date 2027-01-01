<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import type { LocaleCode } from '../../core/i18n'
import { formatDate } from '../../core/i18n/formats'
import { createDoctorsApi, type DoctorsApi } from '../opd/doctorsApi'
import { createReferenceDataApi, type ReferenceDataApi } from '../reference-data/api'
import { labelFor } from '../reference-data/labels'
import { useReferenceList } from '../reference-data/useReferenceList'

/**
 * What a held entry holds, one line per value. The content is unverified, so it may have any shape: a value this screen
 * does not know is shown under its own name rather than left out, because the reviewer approves all of it.
 */
const props = defineProps<{
  changeType: string
  payload: unknown
  referenceApi?: ReferenceDataApi
  doctorsApi?: DoctorsApi
}>()
const { t, locale } = useI18n()
const auth = useAuthStore()

const refApi = props.referenceApi ?? createReferenceDataApi()
const lists = {
  title: useReferenceList('title', refApi),
  gender: useReferenceList('gender', refApi),
  referral: useReferenceList('referral_source', refApi),
  city: useReferenceList('city', refApi),
  relationship: useReferenceList('relationship', refApi),
  allergyType: useReferenceList('allergy_type', refApi),
  severity: useReferenceList('allergy_severity', refApi),
  preCheck: useReferenceList('session_pre_check', refApi),
  sessionReason: useReferenceList('session_skip_reason', refApi),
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
const bedState = {
  codes: 'beds.state',
  known: ['FREE', 'RESERVED', 'OCCUPIED', 'CLEANING', 'BLOCKED'],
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
  ['sessionId', { label: 'held.field.sessionId' }],
  ['systolic', { label: 'mySessions.systolic' }],
  ['diastolic', { label: 'mySessions.diastolic' }],
  ['preChecks', { label: 'mySessions.preChecks', kind: { list: 'preCheck' } }],
  [
    'outcome',
    {
      label: 'mySessions.outcome',
      kind: { codes: 'therapySchedule.status', known: ['DONE', 'PARTIAL', 'SKIPPED'] },
    },
  ],
  ['reasonCode', { label: 'therapySchedule.reason', kind: { list: 'sessionReason' } }],
  ['bedId', { label: 'held.field.bedId' }],
  ['seen', { label: 'held.field.seen' }],
  ['mark', { label: 'held.field.mark' }],
  ['from', { label: 'held.field.fromState', kind: bedState }],
  ['to', { label: 'held.field.toState', kind: bedState }],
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

/** Where one kind of change uses a name for something else. */
const OF_TYPE: Record<string, Field | undefined> = {
  'ipd.bed-state reason': { label: 'beds.reason' },
  'treatment.session-end from': {
    label: 'held.field.fromState',
    kind: { codes: 'therapySchedule.status', known: ['SCHEDULED', 'IN_PROGRESS'] },
  },
}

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

const isObject = (value: unknown): value is Record<string, unknown> =>
  value !== null && typeof value === 'object' && !Array.isArray(value)
const isBlank = (value: unknown) =>
  value === undefined || value === null || (typeof value === 'string' && value.trim() === '')

/**
 * What approving an update does with a field it leaves out, by place. The server writes email, address and city as sent,
 * so a missing one clears the record's, except that it refuses to clear the last of address and city. A missing
 * emergency contact is left alone. Mobile and patient type are required.
 */
function updateEffects(payload: unknown): Map<string, string> {
  const effects = new Map<string, string>()
  if (props.changeType !== 'patient.update' || !isObject(payload)) return effects
  const details = payload.details
  if (!isObject(details)) return effects
  if (isBlank(details.email)) effects.set('details.email', 'held.clearedByUpdate')
  const noPlace = isBlank(details.address) && isBlank(details.cityCode)
  for (const name of ['address', 'cityCode']) {
    if (isBlank(details[name])) {
      effects.set(`details.${name}`, noPlace ? 'held.addressOrCityNeeded' : 'held.clearedByUpdate')
    }
  }
  if (details.emergencyContact === undefined || details.emergencyContact === null) {
    effects.set('details.emergencyContact', 'held.contactUnchanged')
  }
  return effects
}

/** Doctor names by profile number, for a walk-in. Read only by those the server lets read the profiles. */
const doctors = ref(new Map<string, string>())
onMounted(async () => {
  if (!isObject(props.payload) || props.payload.doctorId === undefined) return
  if (!auth.hasFull('user.manage')) return
  try {
    const found = await (props.doctorsApi ?? createDoctorsApi()).list()
    doctors.value = new Map(found.map((doctor) => [String(doctor.id), doctor.name]))
  } catch {
    // The number stays on the screen.
  }
})

function withDoctor(key: string | null, shown: string): string {
  const name = key === 'doctorId' ? doctors.value.get(shown) : undefined
  return name ? `${name} (${shown})` : shown
}

const rows = computed(() => {
  const effects = updateEffects(props.payload)
  const found: Line[] = lines(props.payload)
  for (const key of effects.keys()) {
    if (!found.some((line) => line.key === key)) {
      found.push({ path: key, key, position: null, value: null })
    }
  }
  return found.map(({ path, key, position, value }) => {
    const known =
      key === null ? undefined : (OF_TYPE[`${props.changeType} ${key}`] ?? KNOWN.get(key))
    const name = known ? t(known.label) : path
    const effect = key === null ? undefined : effects.get(key)
    return {
      label: known && position !== null ? `${name} (${position})` : name,
      value: effect ? t(effect) : withDoctor(key, text(value, known?.kind)),
    }
  })
})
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
