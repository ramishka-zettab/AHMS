<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import type { LocaleCode } from '../../core/i18n'
import { useOnline } from '../../core/useOnline'
import type { ReferenceDataApi } from '../reference-data/api'
import { labelFor } from '../reference-data/labels'
import { useReferenceList } from '../reference-data/useReferenceList'
import { errorKey, fieldErrorKeys, isConflict } from '../settings/formatError'
import {
  createIpdApi,
  type BedChange,
  type BedState,
  type IpdApi,
  type SetupBed,
  type SetupRoom,
  type SetupWard,
  type WardType,
} from './api'
import { byNumber } from './beds'
import BedStateDialog from './BedStateDialog.vue'

/** The hospital's wards, rooms and beds (AHMS-74). Room rates are on the price list, not here. */
const props = defineProps<{ api?: IpdApi; refApi?: ReferenceDataApi }>()
const api = props.api ?? createIpdApi()
// As the server's request records.
const CODE_MAX = 50
const NAME_MAX = 200
const NUMBER_MAX = 20
const KINDS: WardType[] = ['PAYING', 'NON_PAYING']

const { t, te, locale } = useI18n()
const online = useOnline()
const { items, options } = useReferenceList('gender', props.refApi)

/** What the form is for; without `row` it adds one. */
type Open =
  | { what: 'ward'; row?: SetupWard }
  | { what: 'room'; ward: SetupWard; row?: SetupRoom }
  | { what: 'bed'; room: SetupRoom; row?: SetupBed }

const wards = ref<SetupWard[] | null>(null)
const open = ref<Open | null>(null)
const form = ref({
  code: '',
  name: '',
  wardType: 'PAYING' as WardType,
  sexCode: null as string | null,
  number: '',
  airConditioned: false,
  active: true,
})
const errors = ref<Record<string, string>>({})
const failure = ref('')
const busy = ref(false)
const changing = ref<{ name: string; bed: SetupBed } | null>(null)

const kinds = computed(() => KINDS.map((kind) => ({ value: kind, title: t(`beds.kind.${kind}`) })))
const sexOf = (code: string) => {
  const item = items.value.find((found) => found.code === code)
  return item ? labelFor(item.labels, locale.value as LocaleCode) : code
}
/** The items in use, and the retired one the open ward already has. */
const sexes = computed(() => {
  const code = form.value.sexCode
  if (!code || options.value.some((option) => option.value === code)) return options.value
  return [...options.value, { value: code, title: sexOf(code) }]
})
const errorsFor = (field: string) => (errors.value[field] ? [t(errors.value[field])] : [])
const title = computed(() => {
  const now = open.value
  if (!now) return ''
  if (now.what === 'ward') return now.row?.name ?? t('wardSetup.addWard')
  if (now.what === 'room')
    return now.row
      ? t('beds.room', { number: now.row.roomNo })
      : t('wardSetup.addRoomTo', { name: now.ward.name })
  return now.row
    ? t('beds.bed', { number: now.row.bedNo })
    : t('wardSetup.addBedTo', { number: now.room.roomNo })
})

async function load() {
  try {
    wards.value = (await api.wards()).map((ward) => ({
      ...ward,
      rooms: ward.rooms
        .map((room) => ({
          ...room,
          beds: [...room.beds].sort((a, b) => byNumber(a.bedNo, b.bedNo)),
        }))
        .sort((a, b) => byNumber(a.roomNo, b.roomNo)),
    }))
  } catch (error) {
    failure.value = errorKey(error)
  }
}

function start(what: Open) {
  failure.value = ''
  errors.value = {}
  form.value = {
    code: '',
    name: '',
    wardType: 'PAYING',
    sexCode: null,
    number: '',
    airConditioned: false,
    active: what.row?.active ?? true,
  }
  if (what.what === 'ward' && what.row) {
    const { code, name, wardType, sexCode } = what.row
    Object.assign(form.value, { code, name, wardType, sexCode })
  } else if (what.what === 'room' && what.row) {
    form.value.number = what.row.roomNo
    form.value.airConditioned = what.row.airConditioned
  } else if (what.what === 'bed' && what.row) form.value.number = what.row.bedNo
  open.value = what
}

function send(now: Open): Promise<void> {
  const { code, name, wardType, sexCode, number, airConditioned, active } = form.value
  if (now.what === 'ward') {
    const ward = {
      code: code.trim().toUpperCase(),
      name: name.trim(),
      wardType,
      sexCode: sexCode || null,
      active,
    }
    return now.row ? api.changeWard(now.row.id, ward, now.row.version) : api.addWard(ward)
  }
  if (now.what === 'room') {
    const room = { roomNo: number.trim(), airConditioned, active }
    return now.row
      ? api.changeRoom(now.row.id, room, now.row.version)
      : api.addRoom(now.ward.id, room)
  }
  const bed = { bedNo: number.trim(), active }
  return now.row ? api.changeBed(now.row.id, bed, now.row.version) : api.addBed(now.room.id, bed)
}

async function save() {
  if (!open.value || busy.value || !online.value) return
  failure.value = ''
  errors.value = {}
  busy.value = true
  try {
    await send(open.value)
    open.value = null
    await load()
  } catch (error) {
    errors.value = fieldErrorKeys(error, te)
    failure.value = isConflict(error) ? 'wardSetup.conflict' : errorKey(error)
  } finally {
    busy.value = false
  }
}

/** Setup only blocks and unblocks; reserving and cleaning are daily work on the bed board. */
const choices = (state: BedState): BedState[] => (state === 'BLOCKED' ? ['FREE'] : ['BLOCKED'])
async function changeState(change: BedChange) {
  if (!online.value) return 'offline.blocked.NEEDS_CONNECTION'
  await api.setUpState(changing.value!.bed.id, change)
  return null
}
/** Reads again also when nothing was saved: after a conflict the next try needs what is there now. */
async function closed() {
  open.value = null
  changing.value = null
  await load()
}

onMounted(load)
</script>

<template>
  <div class="d-flex flex-wrap align-center ga-2 mb-4">
    <h1 class="text-h4">{{ t('wardSetup.title') }}</h1>
    <v-spacer />
    <v-btn
      color="primary"
      :disabled="!online || busy"
      data-test="add-ward"
      @click="start({ what: 'ward' })"
      >{{ t('wardSetup.addWard') }}</v-btn
    >
  </div>
  <p class="mb-4">{{ t('wardSetup.intro') }}</p>
  <v-alert v-if="failure && !open" type="error" class="mb-4" data-test="error">{{
    t(failure)
  }}</v-alert>

  <v-dialog :model-value="!!open" max-width="560" :persistent="busy" @update:model-value="closed">
    <v-card v-if="open">
      <v-card-title class="text-wrap">{{ title }}</v-card-title>
      <form data-test="form" @submit.prevent="save">
        <v-card-text>
          <v-alert v-if="failure" type="error" class="mb-4" data-test="form-error">{{
            t(failure)
          }}</v-alert>
          <template v-if="open.what === 'ward'">
            <v-text-field
              v-model="form.name"
              :label="t('wardSetup.name')"
              :maxlength="NAME_MAX"
              :error-messages="errorsFor('name')"
              data-test="name"
            />
            <v-text-field
              v-model="form.code"
              :label="t('wardSetup.code')"
              :hint="t('wardSetup.codeHint')"
              persistent-hint
              :maxlength="CODE_MAX"
              :disabled="!!open.row"
              :error-messages="errorsFor('code')"
              data-test="code"
            />
            <v-select
              v-model="form.wardType"
              :items="kinds"
              :label="t('wardSetup.kind')"
              :disabled="!!open.row"
              :error-messages="errorsFor('wardType')"
              data-test="kind"
            />
            <v-select
              v-model="form.sexCode"
              :items="sexes"
              :label="t('wardSetup.sex')"
              :hint="t('wardSetup.sexHint')"
              persistent-hint
              clearable
              :error-messages="errorsFor('sexCode')"
              data-test="sex"
            />
          </template>
          <template v-else>
            <v-text-field
              v-model="form.number"
              :label="t(open.what === 'room' ? 'wardSetup.roomNo' : 'wardSetup.bedNo')"
              :maxlength="NUMBER_MAX"
              :error-messages="errorsFor(open.what === 'room' ? 'roomNo' : 'bedNo')"
              data-test="number"
            />
            <v-checkbox
              v-if="open.what === 'room'"
              v-model="form.airConditioned"
              :label="t('wardSetup.ac')"
              data-test="ac"
            />
          </template>
          <v-checkbox
            v-model="form.active"
            :label="t('therapyRooms.active')"
            :error-messages="errorsFor('active')"
            data-test="active"
          />
        </v-card-text>
        <v-card-actions>
          <v-spacer />
          <v-btn :disabled="busy" data-test="close-form" @click="closed">{{
            t('treatmentPlans.close')
          }}</v-btn>
          <v-btn type="submit" color="primary" :loading="busy" :disabled="!online">{{
            t('treatmentPlans.save')
          }}</v-btn>
        </v-card-actions>
      </form>
    </v-card>
  </v-dialog>

  <p v-if="wards && !wards.length" data-test="empty">{{ t('wardSetup.empty') }}</p>
  <v-card v-for="ward in wards ?? []" :key="ward.id" class="mb-4" data-test="ward">
    <v-card-title class="d-flex flex-wrap align-center ga-2">
      <h2 class="text-h6">{{ ward.name }}</h2>
      <v-chip size="small">{{ ward.code }}</v-chip>
      <v-chip size="small">{{ t(`beds.kind.${ward.wardType}`) }}</v-chip>
      <v-chip v-if="ward.sexCode" size="small">{{ sexOf(ward.sexCode) }}</v-chip>
      <v-chip v-if="!ward.active" size="small" color="warning">{{
        t('therapyRooms.inactive')
      }}</v-chip>
      <v-spacer />
      <v-btn
        size="small"
        variant="text"
        :disabled="!online || busy"
        :aria-label="t('wardSetup.changeNamed', { name: ward.name })"
        data-test="change-ward"
        @click="start({ what: 'ward', row: ward })"
        >{{ t('treatmentPlans.change') }}</v-btn
      >
      <v-btn
        size="small"
        :disabled="!online || busy"
        :aria-label="t('wardSetup.addRoomTo', { name: ward.name })"
        data-test="add-room"
        @click="start({ what: 'room', ward })"
        >{{ t('wardSetup.addRoom') }}</v-btn
      >
    </v-card-title>
    <v-card-text>
      <p v-if="!ward.rooms.length">{{ t('wardSetup.noRooms') }}</p>
      <v-table v-else>
        <thead>
          <tr>
            <th scope="col">{{ t('wardSetup.room') }}</th>
            <th scope="col">{{ t('wardSetup.cooling') }}</th>
            <th scope="col">{{ t('wardSetup.beds') }}</th>
            <th scope="col"></th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="room in ward.rooms" :key="room.id" data-test="room">
            <td>
              {{ room.roomNo }}
              <v-chip v-if="!room.active" size="x-small" color="warning">{{
                t('therapyRooms.inactive')
              }}</v-chip>
            </td>
            <td>{{ t(room.airConditioned ? 'beds.ac' : 'beds.nonAc') }}</td>
            <td>
              <div
                v-for="bed in room.beds"
                :key="bed.id"
                class="d-flex flex-wrap align-center ga-2"
                data-test="bed"
              >
                <span v-if="ward.wardType === 'NON_PAYING'">{{ bed.bedNo }}</span>
                <span>{{ t(`beds.state.${bed.state}`) }}</span>
                <span v-if="bed.reason">({{ bed.reason }})</span>
                <v-chip v-if="!bed.active" size="x-small" color="warning">{{
                  t('therapyRooms.inactive')
                }}</v-chip>
                <v-btn
                  v-if="bed.state !== 'OCCUPIED'"
                  size="small"
                  variant="text"
                  :disabled="!online || busy"
                  :aria-label="
                    t(bed.state === 'BLOCKED' ? 'wardSetup.unblockNamed' : 'wardSetup.blockNamed', {
                      name: ward.wardType === 'PAYING' ? room.roomNo : bed.bedNo,
                    })
                  "
                  data-test="state"
                  @click="
                    changing = {
                      name:
                        ward.wardType === 'PAYING'
                          ? t('beds.room', { number: room.roomNo })
                          : t('beds.bed', { number: bed.bedNo }),
                      bed,
                    }
                  "
                  >{{
                    t(bed.state === 'BLOCKED' ? 'beds.action.UNBLOCK' : 'beds.action.BLOCKED')
                  }}</v-btn
                >
                <v-btn
                  v-if="ward.wardType === 'NON_PAYING'"
                  size="small"
                  variant="text"
                  :disabled="!online || busy"
                  :aria-label="t('wardSetup.changeNamed', { name: bed.bedNo })"
                  data-test="change-bed"
                  @click="start({ what: 'bed', room, row: bed })"
                  >{{ t('treatmentPlans.change') }}</v-btn
                >
              </div>
            </td>
            <td>
              <v-btn
                size="small"
                variant="text"
                :disabled="!online || busy"
                :aria-label="t('wardSetup.changeNamed', { name: room.roomNo })"
                data-test="change-room"
                @click="start({ what: 'room', ward, row: room })"
                >{{ t('treatmentPlans.change') }}</v-btn
              >
              <v-btn
                v-if="ward.wardType === 'NON_PAYING'"
                size="small"
                variant="text"
                :disabled="!online || busy"
                :aria-label="t('wardSetup.addBedTo', { number: room.roomNo })"
                data-test="add-bed"
                @click="start({ what: 'bed', room })"
                >{{ t('wardSetup.addBed') }}</v-btn
              >
            </td>
          </tr>
        </tbody>
      </v-table>
    </v-card-text>
  </v-card>
  <BedStateDialog
    v-if="changing"
    :name="changing.name"
    :from="changing.bed.state"
    :choices="choices(changing.bed.state)"
    :seen="changing.bed.mark"
    :save="changeState"
    @close="closed"
    @saved="closed"
  />
</template>
