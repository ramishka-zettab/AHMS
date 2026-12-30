/**
 * Quick registration without a connection (AHMS-100). A refused registration would take the patient's walk-in with
 * it, so what the server will check is checked here first, with the rules pulled to this computer.
 */
import { createIdbCounterStore } from '../../core/offline/counterStore'
import { getRecord } from '../../core/offline/localStore'
import { createTempNumberGenerator, PATIENT_TEMP_SPEC } from '../../core/offline/tempNumber'
import type { QuickRegisterRequest } from './api'

/** The same bounds as the server's validator. */
const NAME_MAX = 200
const MAX_AGE_YEARS = 150

interface RegistrationRules {
  phoneDigits: number
  adultAgeYears: number
}

/** Field name to message key; empty when the request can be saved. */
export async function checkQuickRegistration(
  r: QuickRegisterRequest,
): Promise<Record<string, string>> {
  // Without stored rules the server is left to judge them.
  const rules = await getRecord<RegistrationRules | null>('snapshot', 'registrationRules')
  const problems: Record<string, string> = {}
  const problem = (field: string, key: string) => (problems[field] ??= `validation.${key}`)
  const text = (field: string, value: string | null | undefined) => {
    if (!value?.trim()) problem(field, 'NotBlank')
    else if (value.length > NAME_MAX) problem(field, 'Size')
  }

  text('firstName', r.firstName)
  if (r.lastName && r.lastName.length > NAME_MAX) problem('lastName', 'Size')
  if (!r.sexCode) problem('sexCode', 'NotNull')
  if (r.ageYears === null) problem('ageYears', 'NotNull')
  else if (r.ageYears > MAX_AGE_YEARS) problem('ageYears', 'Range')
  text('mobile', r.mobile)
  if (rules && !new RegExp(`^[0-9]{${rules.phoneDigits}}$`).test(r.mobile)) {
    problem('mobile', 'PhoneDigits')
  }
  if (!r.language) problem('language', 'NotNull')
  if (!r.patientType) problem('patientType', 'NotNull')

  const { signed, signedBy, guardianName } = r.privacyNotice
  if (!signed) problem('privacyNotice.signed', 'AssertTrue')
  if (!signedBy) problem('privacyNotice.signedBy', 'NotNull')
  else if (signedBy !== 'PATIENT') {
    text('privacyNotice.guardianName', guardianName)
    if (!r.privacyNotice.guardianRelationshipCode) {
      problem('privacyNotice.guardianRelationshipCode', 'NotNull')
    }
  }
  if (rules && r.ageYears !== null && r.ageYears < rules.adultAgeYears && signedBy !== 'GUARDIAN') {
    problem('privacyNotice.signedBy', 'GuardianRequired')
  }
  return problems
}

export async function nextPatientTempNumber(deviceShortName: string): Promise<string> {
  const numbers = createTempNumberGenerator(deviceShortName, createIdbCounterStore())
  return numbers.next('PATIENT', PATIENT_TEMP_SPEC)
}
