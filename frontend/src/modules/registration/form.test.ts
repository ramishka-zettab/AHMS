import { describe, expect, it } from 'vitest'
import { emptyForm, missingFields, stepOfField, toPreview, toRequest } from './form'

const today = '2026-06-15'

function filled() {
  return {
    ...emptyForm(),
    firstName: 'Ann',
    sexCode: 'F',
    age: '40',
    mobile: '0700000000',
    language: 'EN',
    address: '1 Sample Road',
    contactName: 'Bo',
    relationshipCode: 'SPOUSE',
    contactPhone: '0700000001',
    patientType: 'PAYING',
    allergyStatus: 'NONE_KNOWN',
    signed: true,
    signedBy: 'PATIENT',
  }
}

describe('registration form', () => {
  it('lets a complete form through every step', () => {
    for (let step = 0; step < 4; step++) expect(missingFields(step, filled(), today)).toEqual([])
  })

  it('names what is missing on each step of an empty form', () => {
    const empty = emptyForm()
    expect(missingFields(0, empty, today)).toEqual(['firstName', 'sexCode', 'dateOfBirth'])
    expect(missingFields(1, empty, today)).toEqual(['mobile', 'language', 'address'])
    expect(missingFields(2, empty, today)).toEqual([
      'emergencyContact.name',
      'emergencyContact.relationshipCode',
      'emergencyContact.phone',
      'patientType',
      'allergyStatus',
    ])
    expect(missingFields(3, empty, today)).toEqual([
      'privacyNotice.signed',
      'privacyNotice.signedBy',
    ])
  })

  it('refuses a date of birth in the future and an age that is not a whole number', () => {
    const future = { ...filled(), age: '', dateOfBirth: '2026-06-16' }
    expect(missingFields(0, future, today)).toEqual(['dateOfBirth'])
    expect(missingFields(0, { ...filled(), age: '4.5' }, today)).toEqual(['ageYears'])
  })

  it('needs allergy details when the patient has allergies', () => {
    const form = { ...filled(), allergyStatus: 'RECORDED' }
    expect(missingFields(2, form, today)).toEqual(['allergies[0].substance'])
  })

  it('needs the guardian name when someone else signs', () => {
    const form = { ...filled(), signedBy: 'GUARDIAN' }
    expect(missingFields(3, form, today)).toEqual([
      'privacyNotice.guardianName',
      'privacyNotice.guardianRelationshipCode',
    ])
  })

  it('builds the request, leaving blanks and unused allergy rows out', () => {
    const request = toRequest(filled())
    expect(request).toMatchObject({
      firstName: 'Ann',
      ageYears: 40,
      dateOfBirth: null,
      lastName: null,
      nic: null,
      allergies: [],
      emergencyContact: { name: 'Bo', relationshipCode: 'SPOUSE', phone: '0700000001' },
      privacyNotice: {
        signed: true,
        signedBy: 'PATIENT',
        guardianName: null,
        guardianRelationshipCode: null,
        noticeVersion: null,
        photoConsent: false,
        researchConsent: false,
      },
    })
  })

  it('drops a guardian name when the patient signs', () => {
    const request = toRequest({ ...filled(), guardianName: 'Kamal' })
    expect(request.privacyNotice.guardianName).toBeNull()
  })

  it('previews only once there is something that identifies a person', () => {
    expect(toPreview(emptyForm())).toBeNull()
    expect(toPreview({ ...emptyForm(), age: '40' })).toBeNull()
    expect(toPreview({ ...emptyForm(), firstName: ' Ann ' })).toMatchObject({ firstName: 'Ann' })
  })

  it('finds the step that holds a field the server rejected', () => {
    expect(stepOfField('dateOfBirth')).toBe(0)
    expect(stepOfField('cityCode')).toBe(1)
    expect(stepOfField('emergencyContact.phone')).toBe(2)
    expect(stepOfField('allergies[0].substance')).toBe(2)
    expect(stepOfField('privacyNotice.signedBy')).toBe(3)
  })
})
