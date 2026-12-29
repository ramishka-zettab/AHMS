<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useOnline } from '../../core/useOnline'
import { createReferenceDataApi, type ReferenceDataApi } from '../reference-data/api'
import { labelFor } from '../reference-data/labels'
import type { LocaleCode } from '../reference-data/types'
import { useReferenceList } from '../reference-data/useReferenceList'
import { errorKey, fieldErrorKeys, isConflict } from '../settings/formatError'
import {
  createDoctorsApi,
  type DoctorProfile,
  type DoctorsApi,
  type DoctorUser,
} from './doctorsApi'

const props = defineProps<{ api?: DoctorsApi; refApi?: ReferenceDataApi }>()
const api = props.api ?? createDoctorsApi()
const { t, te, locale } = useI18n()
const online = useOnline()
const { items: genderItems, options: genders } = useReferenceList(
  'gender',
  props.refApi ?? createReferenceDataApi(),
)

// As the server's request record.
const MAX = { registrationNumber: 50, title: 100, room: 50 }

const doctors = ref<DoctorProfile[]>([])
const users = ref<DoctorUser[]>([])
const loaded = ref(false)
/** The profile being changed, `new` for another one, or null when no form is open. */
const open = ref<DoctorProfile | 'new' | null>(null)
const form = reactive({
  userId: '',
  registrationNumber: '',
  title: '',
  room: '',
  genderCode: '',
  active: true,
})
const busy = ref(false)
const error = ref<string | null>(null)
const fields = ref<Record<string, string>>({})

/** Retired items included: a profile may still hold one. */
const genderLabel = (code: string | null) => {
  const item = genderItems.value.find((i) => i.code === code)
  return item ? labelFor(item.labels, locale.value as LocaleCode) : (code ?? '')
}

/** The active genders, and the retired one the open profile already has. */
const genderChoices = computed(() => {
  const code = open.value && open.value !== 'new' ? open.value.genderCode : null
  if (!code || genders.value.some((o) => o.value === code)) return genders.value
  return [...genders.value, { value: code, title: genderLabel(code) }]
})

function fail(e: unknown) {
  fields.value = fieldErrorKeys(e, te)
  // When adding, a conflict is a second profile; when changing, someone else saved first.
  error.value = isConflict(e) && open.value === 'new' ? 'doctors.duplicate' : errorKey(e)
}

async function load() {
  ;[doctors.value, users.value] = await Promise.all([api.list(), api.users()])
  loaded.value = true
}

function start(doctor: DoctorProfile | 'new') {
  error.value = null
  fields.value = {}
  const current = doctor === 'new' ? null : doctor
  Object.assign(form, {
    userId: '',
    registrationNumber: current?.registrationNumber ?? '',
    title: current?.title ?? '',
    room: current?.room ?? '',
    genderCode: current?.genderCode ?? '',
    active: current?.active ?? true,
  })
  open.value = doctor
}

async function submit() {
  const current = open.value
  if (!current || busy.value || !online.value) return
  busy.value = true
  error.value = null
  fields.value = {}
  const body = {
    registrationNumber: form.registrationNumber.trim(),
    title: form.title.trim() || null,
    room: form.room.trim() || null,
    genderCode: form.genderCode || null,
    active: form.active,
  }
  try {
    if (current === 'new') {
      await api.create({ userId: form.userId ? Number(form.userId) : undefined, ...body })
    } else {
      await api.update(current.id, { ...body, version: current.version })
    }
    open.value = null
    await load()
  } catch (e) {
    fail(e)
  } finally {
    busy.value = false
  }
}

onMounted(() => load().catch(fail))
</script>

<template>
  <div class="d-flex flex-wrap align-center ga-2 mb-4">
    <h1 class="text-h4">{{ t('doctors.title') }}</h1>
    <v-spacer />
    <v-btn color="primary" data-test="add" :disabled="!online || busy" @click="start('new')">{{
      t('doctors.add')
    }}</v-btn>
  </div>
  <v-alert v-if="error" type="error" class="mb-4" data-test="error">{{ t(error) }}</v-alert>

  <v-card v-if="open" class="pa-4 mb-4">
    <form @submit.prevent="submit">
      <h2 class="text-h6 mb-2">
        {{ open === 'new' ? t('doctors.add') : open.name }}
      </h2>
      <label v-if="open === 'new'" class="doctors-field">
        {{ t('doctors.user') }}
        <select v-model="form.userId" data-test="user">
          <option value="">{{ t('doctors.choose') }}</option>
          <option v-for="user in users" :key="user.id" :value="String(user.id)">
            {{ user.name }}
          </option>
        </select>
        <span v-if="fields.userId" class="text-error">{{ t(fields.userId) }}</span>
      </label>
      <label class="doctors-field">
        {{ t('doctors.registrationNumber') }}
        <input
          v-model="form.registrationNumber"
          :maxlength="MAX.registrationNumber"
          data-test="registration"
        />
        <span v-if="fields.registrationNumber" class="text-error">{{
          t(fields.registrationNumber)
        }}</span>
      </label>
      <label class="doctors-field">
        {{ t('doctors.doctorTitle') }}
        <input v-model="form.title" :maxlength="MAX.title" data-test="title" />
        <span v-if="fields.title" class="text-error">{{ t(fields.title) }}</span>
      </label>
      <label class="doctors-field">
        {{ t('doctors.room') }}
        <input v-model="form.room" :maxlength="MAX.room" data-test="room" />
        <span v-if="fields.room" class="text-error">{{ t(fields.room) }}</span>
      </label>
      <label class="doctors-field">
        {{ t('doctors.gender') }}
        <select v-model="form.genderCode" data-test="gender">
          <option value="">{{ t('doctors.choose') }}</option>
          <option v-for="option in genderChoices" :key="option.value" :value="option.value">
            {{ option.title }}
          </option>
        </select>
        <span v-if="fields.genderCode" class="text-error">{{ t(fields.genderCode) }}</span>
      </label>
      <label class="d-block mb-3">
        <input v-model="form.active" type="checkbox" data-test="active" />
        {{ t('doctors.active') }}
      </label>
      <div class="d-flex ga-2">
        <v-btn type="submit" color="primary" :loading="busy" :disabled="!online">{{
          t('doctors.save')
        }}</v-btn>
        <v-btn variant="text" :disabled="busy" @click="open = null">{{
          t('doctors.cancel')
        }}</v-btn>
      </div>
    </form>
  </v-card>

  <p v-if="loaded && doctors.length === 0" data-test="empty">{{ t('doctors.empty') }}</p>
  <v-table v-else-if="doctors.length" density="compact">
    <thead>
      <tr>
        <th scope="col">{{ t('doctors.name') }}</th>
        <th scope="col">{{ t('doctors.registrationNumber') }}</th>
        <th scope="col">{{ t('doctors.doctorTitle') }}</th>
        <th scope="col">{{ t('doctors.room') }}</th>
        <th scope="col">{{ t('doctors.gender') }}</th>
        <th scope="col">{{ t('doctors.status') }}</th>
        <th scope="col"></th>
      </tr>
    </thead>
    <tbody>
      <tr v-for="d in doctors" :key="d.id" :data-test="`doctor-${d.id}`">
        <td>{{ d.name }}</td>
        <td>{{ d.registrationNumber }}</td>
        <td>{{ d.title }}</td>
        <td>{{ d.room }}</td>
        <td>{{ genderLabel(d.genderCode) }}</td>
        <td>{{ t(d.active ? 'doctors.active' : 'doctors.inactive') }}</td>
        <td>
          <v-btn
            variant="text"
            size="small"
            :disabled="!online || busy"
            :data-test="`edit-${d.id}`"
            @click="start(d)"
            >{{ t('doctors.edit') }}</v-btn
          >
        </td>
      </tr>
    </tbody>
  </v-table>
</template>

<style scoped>
.doctors-field {
  display: block;
  max-width: 480px;
  margin-bottom: 8px;
}
.doctors-field input,
.doctors-field select {
  display: block;
  width: 100%;
  border: 1px solid currentcolor;
  border-radius: 4px;
  padding: 6px 8px;
}
</style>
