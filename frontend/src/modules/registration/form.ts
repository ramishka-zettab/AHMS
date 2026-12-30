/** The wizard's state and pure rules. Business rules (phone length, adult age) stay on the server. */

/** Pause in typing before duplicates are looked up. */
export const PREVIEW_DELAY_MS = 400

export const STEPS = ['personal', 'contact', 'care', 'privacy'] as const

export const LANGUAGES = ['EN', 'SI', 'TA'] as const
export const PATIENT_TYPES = ['PAYING', 'NON_PAYING'] as const
export const ALLERGY_STATUSES = ['NONE_KNOWN', 'RECORDED'] as const
export const SIGNERS = ['PATIENT', 'GUARDIAN', 'NEXT_OF_KIN'] as const

export interface AllergyRow {
  substance: string
  allergyTypeCode: string | null
  severityCode: string | null
  reaction: string
}

export const emptyAllergy = (): AllergyRow => ({
  substance: '',
  allergyTypeCode: null,
  severityCode: null,
  reaction: '',
})

export const emptyForm = () => ({
  titleCode: null as string | null,
  firstName: '',
  lastName: '',
  sexCode: null as string | null,
  dateOfBirth: '',
  age: '',
  nic: '',
  referredByCode: null as string | null,
  mobile: '',
  otherPhone: '',
  email: '',
  address: '',
  cityCode: null as string | null,
  language: null as string | null,
  contactName: '',
  relationshipCode: null as string | null,
  contactPhone: '',
  patientType: null as string | null,
  allergyStatus: null as string | null,
  allergies: [emptyAllergy()],
  signed: false,
  signedBy: null as string | null,
  guardianName: '',
  guardianRelationshipCode: null as string | null,
  noticeVersion: null as number | null,
  photoConsent: false,
  researchConsent: false,
})

export type RegistrationForm = ReturnType<typeof emptyForm>

const text = (value: string | null | undefined) => value?.trim() || null
const isWholeNumber = (value: string) => /^\d+$/.test(value.trim())

/** The required fields of one step that are still empty or unusable, as server field paths. */
export function missingFields(step: number, f: RegistrationForm, today: string): string[] {
  const missing: string[] = []
  const need = (field: string, value: unknown) => {
    if (!(typeof value === 'string' ? value.trim() : value)) missing.push(field)
  }
  if (step === 0) {
    need('firstName', f.firstName)
    need('sexCode', f.sexCode)
    if (text(f.age)) {
      if (!isWholeNumber(f.age)) missing.push('ageYears')
    } else if (!f.dateOfBirth || f.dateOfBirth > today) {
      missing.push('dateOfBirth')
    }
  } else if (step === 1) {
    need('mobile', f.mobile)
    need('language', f.language)
    if (!text(f.address) && !f.cityCode) missing.push('address')
  } else if (step === 2) {
    need('emergencyContact.name', f.contactName)
    need('emergencyContact.relationshipCode', f.relationshipCode)
    need('emergencyContact.phone', f.contactPhone)
    need('patientType', f.patientType)
    need('allergyStatus', f.allergyStatus)
    if (f.allergyStatus === 'RECORDED') {
      f.allergies.forEach((a, i) => need(`allergies[${i}].substance`, a.substance))
    }
  } else {
    need('privacyNotice.signed', f.signed)
    need('privacyNotice.signedBy', f.signedBy)
    if (f.signedBy && f.signedBy !== 'PATIENT') {
      need('privacyNotice.guardianName', f.guardianName)
      need('privacyNotice.guardianRelationshipCode', f.guardianRelationshipCode)
    }
  }
  return missing
}

export function toRequest(f: RegistrationForm) {
  return {
    titleCode: f.titleCode,
    firstName: f.firstName.trim(),
    lastName: text(f.lastName),
    sexCode: f.sexCode,
    // The server takes one of the two; a typed age wins because it clears the date on screen.
    dateOfBirth: text(f.age) ? null : text(f.dateOfBirth),
    ageYears: text(f.age) ? Number(f.age) : null,
    nic: text(f.nic),
    language: f.language,
    patientType: f.patientType,
    referredByCode: f.referredByCode,
    mobile: f.mobile.trim(),
    otherPhone: text(f.otherPhone),
    email: text(f.email),
    address: text(f.address),
    cityCode: f.cityCode,
    emergencyContact: {
      name: f.contactName.trim(),
      relationshipCode: f.relationshipCode,
      phone: f.contactPhone.trim(),
    },
    allergyStatus: f.allergyStatus,
    allergies:
      f.allergyStatus === 'RECORDED'
        ? f.allergies.map((a) => ({
            substance: a.substance.trim(),
            allergyTypeCode: a.allergyTypeCode,
            severityCode: a.severityCode,
            reaction: text(a.reaction),
          }))
        : [],
    privacyNotice: {
      signed: f.signed,
      signedBy: f.signedBy,
      guardianName: f.signedBy === 'PATIENT' ? null : text(f.guardianName),
      guardianRelationshipCode: f.signedBy === 'PATIENT' ? null : f.guardianRelationshipCode,
      noticeVersion: f.noticeVersion,
      photoConsent: f.photoConsent,
      researchConsent: f.researchConsent,
    },
  }
}

export type RegisterRequest = ReturnType<typeof toRequest>

/** What to look duplicates up with, or null while nothing typed yet identifies a person. */
export function toPreview(f: RegistrationForm) {
  if (!text(f.firstName) && !text(f.mobile) && !text(f.nic)) return null
  const age = isWholeNumber(f.age) ? Number(f.age) : null
  return {
    firstName: text(f.firstName),
    lastName: text(f.lastName),
    dateOfBirth: age === null ? text(f.dateOfBirth) : null,
    ageYears: age,
    mobile: text(f.mobile),
    nic: text(f.nic),
  }
}

export type PreviewRequest = NonNullable<ReturnType<typeof toPreview>>

const CONTACT_FIELDS = ['mobile', 'otherPhone', 'email', 'address', 'cityCode', 'language']
const CARE_FIELDS = ['patientType', 'allergyStatus']

export function stepOfField(field: string): number {
  if (CONTACT_FIELDS.includes(field)) return 1
  if (/^(emergencyContact|allergies)/.test(field) || CARE_FIELDS.includes(field)) return 2
  if (field.startsWith('privacyNotice')) return 3
  return 0
}

const LABEL_KEYS: Record<string, string> = {
  'emergencyContact.name': 'contactName',
  'emergencyContact.relationshipCode': 'relationshipCode',
  'emergencyContact.phone': 'contactPhone',
  'privacyNotice.signed': 'signed',
  'privacyNotice.signedBy': 'signedBy',
  'privacyNotice.guardianName': 'guardianName',
  'privacyNotice.guardianRelationshipCode': 'guardianRelationshipCode',
}

/** The `registration.field.*` key that names a server field path on screen. */
export function labelKeyOf(field: string): string {
  return LABEL_KEYS[field] ?? field.replace(/^allergies\[\d+\]\./, '')
}
