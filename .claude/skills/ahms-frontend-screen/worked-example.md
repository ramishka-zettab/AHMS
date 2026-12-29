# Worked example: room cleaning screen

The screen for the API in the [backend worked example](../ahms-backend-module/worked-example.md). It is not part of AHMS; copy the shape, not the names.

**Verified (AHMS-58):** every file and edit below was placed in `frontend/`, then `npm run lint`, `npm test` (41 files, 361 tests) and `npm run build` passed; they were then removed. It was not opened in a browser, so the tablet layout and accessibility were not checked by eye. The Sinhala and Tamil are unreviewed drafts.

## 1. `modules/room-cleaning/api.ts`

```ts
import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'

const BASE = '/api/v1/room-cleanings'

export interface Cleaning {
  id: number
  wardCode: string
  note: string
  recordedBy: string
  recordedAt: string
}

export interface CleaningPage {
  items: Cleaning[]
  page: number
  totalPages: number
}

export function createRoomCleaningApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    async list(page: number): Promise<CleaningPage> {
      return (await client.get<CleaningPage>(BASE, { params: { page } })).data
    },
    async record(wardCode: string, note: string): Promise<Cleaning> {
      return (await client.post<Cleaning>(BASE, { wardCode, note })).data
    },
  }
}

export type RoomCleaningApi = ReturnType<typeof createRoomCleaningApi>
```

## 2. `modules/room-cleaning/RoomCleaningPage.vue`

```vue
<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { formatDateTime } from '../../core/i18n/formats'
import type { LocaleCode } from '../../core/i18n'
import { useOnline } from '../../core/useOnline'
import { errorKey, fieldErrorKeys } from '../settings/formatError'
import { createRoomCleaningApi, type Cleaning, type RoomCleaningApi } from './api'

/** The same limits as the API's request record, so a mistake shows before the round trip. */
const WARD_MAX = 20
const NOTE_MAX = 200

const props = defineProps<{ api?: RoomCleaningApi }>()
const api = props.api ?? createRoomCleaningApi()
const { t, te, locale } = useI18n()
const online = useOnline()

const rows = ref<Cleaning[]>([])
const page = ref(0)
const pages = ref(1)
const wardCode = ref('')
const note = ref('')
const busy = ref(false)
const saved = ref(false)
const failure = ref('')
const fields = ref<Record<string, string>>({})

const messagesFor = (field: string) => (fields.value[field] ? [t(fields.value[field])] : [])
const when = (value: string) => formatDateTime(value, locale.value as LocaleCode)
const canSave = computed(() => online.value && !busy.value)

async function load(next: number) {
  try {
    const result = await api.list(next)
    rows.value = result.items
    page.value = result.page
    pages.value = result.totalPages
    failure.value = ''
  } catch (error) {
    failure.value = errorKey(error)
  }
}

async function save() {
  if (!canSave.value) return
  saved.value = false
  failure.value = ''
  const missing: Record<string, string> = {}
  if (!wardCode.value.trim()) missing.wardCode = 'validation.NotBlank'
  if (!note.value.trim()) missing.note = 'validation.NotBlank'
  fields.value = missing
  if (Object.keys(missing).length) return
  busy.value = true
  try {
    await api.record(wardCode.value.trim(), note.value.trim())
    note.value = ''
    saved.value = true
    await load(0)
  } catch (error) {
    fields.value = fieldErrorKeys(error, te)
    failure.value = errorKey(error)
  } finally {
    busy.value = false
  }
}

onMounted(() => load(0))
</script>

<template>
  <h1 class="text-h4 mb-4">{{ t('roomCleaning.log.title') }}</h1>
  <v-alert v-if="!online" type="warning" class="mb-4" data-test="offline">{{
    t('roomCleaning.log.offline')
  }}</v-alert>
  <v-alert v-if="failure" type="error" class="mb-4" data-test="error">{{ t(failure) }}</v-alert>

  <v-card class="pa-4 mb-4">
    <form data-test="cleaning-form" @submit.prevent="save">
      <v-row>
        <v-col cols="12" sm="4">
          <v-text-field
            v-model="wardCode"
            :label="t('roomCleaning.log.ward')"
            :maxlength="WARD_MAX"
            :error-messages="messagesFor('wardCode')"
            data-test="ward"
          />
        </v-col>
        <v-col cols="12" sm="8">
          <v-text-field
            v-model="note"
            :label="t('roomCleaning.log.note')"
            :maxlength="NOTE_MAX"
            :error-messages="messagesFor('note')"
            data-test="note"
          />
        </v-col>
      </v-row>
      <v-btn type="submit" color="primary" :loading="busy" :disabled="!canSave" data-test="save">{{
        t('roomCleaning.log.save')
      }}</v-btn>
      <v-alert v-if="saved" type="success" class="mt-3" data-test="saved">{{
        t('roomCleaning.log.saved')
      }}</v-alert>
    </form>
  </v-card>

  <v-card class="pa-4">
    <p v-if="!rows.length" data-test="empty">{{ t('roomCleaning.log.empty') }}</p>
    <!-- v-table scrolls sideways on a narrow screen instead of squeezing the page. -->
    <v-table v-else density="compact">
      <thead>
        <tr>
          <th scope="col">{{ t('roomCleaning.log.recordedAt') }}</th>
          <th scope="col">{{ t('roomCleaning.log.ward') }}</th>
          <th scope="col">{{ t('roomCleaning.log.note') }}</th>
          <th scope="col">{{ t('roomCleaning.log.recordedBy') }}</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="row in rows" :key="row.id" data-test="row">
          <td>{{ when(row.recordedAt) }}</td>
          <td>{{ row.wardCode }}</td>
          <!-- Typed by staff: shown exactly as stored, never translated. -->
          <td>{{ row.note }}</td>
          <td>{{ row.recordedBy }}</td>
        </tr>
      </tbody>
    </v-table>
    <div v-if="pages > 1" class="d-flex ga-2 mt-2">
      <v-btn variant="text" :disabled="page === 0" @click="load(page - 1)">{{
        t('roomCleaning.log.previous')
      }}</v-btn>
      <v-btn variant="text" :disabled="page >= pages - 1" @click="load(page + 1)">{{
        t('roomCleaning.log.next')
      }}</v-btn>
    </div>
  </v-card>
</template>
```

## 3. `modules/room-cleaning/RoomCleaningPage.test.ts`

```ts
import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { createAppVuetify } from '../../app/vuetify'
import { ApiRequestError } from '../../core/http/apiError'
import { createAppI18n } from '../../core/i18n'
import { menuLabels, mountApp, testUser } from '../../test/mountApp'
import type { RoomCleaningApi } from './api'
import RoomCleaningPage from './RoomCleaningPage.vue'

const row = {
  id: 1,
  wardCode: 'K',
  note: 'වාට්ටුව',
  recordedBy: 'n.one',
  recordedAt: '2027-01-02T03:00:00Z',
}
const fakeApi = (overrides: Partial<RoomCleaningApi> = {}): RoomCleaningApi => ({
  list: vi.fn().mockResolvedValue({ items: [row], page: 0, totalPages: 1 }),
  record: vi.fn().mockResolvedValue(row),
  ...overrides,
})

async function open(api = fakeApi()) {
  const wrapper = mount(RoomCleaningPage, {
    props: { api },
    global: { plugins: [createAppVuetify(), createAppI18n('en')] },
  })
  await flushPromises()
  return { wrapper, api }
}

async function fill(wrapper: Awaited<ReturnType<typeof open>>['wrapper']) {
  await wrapper.find('[data-test="ward"] input').setValue(' K ')
  await wrapper.find('[data-test="note"] input').setValue('Cleaned')
  await wrapper.find('[data-test="cleaning-form"]').trigger('submit')
  await flushPromises()
}

afterEach(() => vi.restoreAllMocks())

describe('room cleaning page', () => {
  it('lists what was recorded, with the note as typed', async () => {
    const { wrapper } = await open()
    expect(wrapper.find('[data-test="row"]').text()).toContain('වාට්ටුව')
  })

  it('sends trimmed values and reloads', async () => {
    const { wrapper, api } = await open()
    await fill(wrapper)
    expect(api.record).toHaveBeenCalledWith('K', 'Cleaned')
    expect(api.list).toHaveBeenCalledTimes(2)
    expect(wrapper.find('[data-test="saved"]').exists()).toBe(true)
  })

  it('does not send empty fields', async () => {
    const { wrapper, api } = await open()
    await wrapper.find('[data-test="cleaning-form"]').trigger('submit')
    expect(api.record).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('This field cannot be blank.')
  })

  it('shows the server field error', async () => {
    const error = new ApiRequestError(400, {
      code: 'VALIDATION_FAILED',
      messageKey: 'error.validation',
      fieldErrors: [{ field: 'wardCode', messageKey: 'validation.UnknownCode' }],
      traceId: 't',
    })
    const { wrapper } = await open(fakeApi({ record: vi.fn().mockRejectedValue(error) }))
    await fill(wrapper)
    expect(wrapper.text()).toContain('Choose a value from the list.')
  })

  it('cannot save while offline', async () => {
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    const { wrapper, api } = await open()
    await fill(wrapper)
    expect(wrapper.find('[data-test="offline"]').exists()).toBe(true)
    expect(api.record).not.toHaveBeenCalled()
  })

  it('is kept from a user without nursing.note', async () => {
    const { router } = await mountApp('/room-cleaning', testUser({ permissions: [] }))
    expect(router.currentRoute.value.name).toBe('no-access')
    expect(menuLabels()).not.toContain('Room cleaning')
    document.body.innerHTML = ''
  })
})
```

## 4. Edits to shared files

`app/router.ts` (import the page, add the route before `/no-access`):

```ts
{
  path: '/room-cleaning',
  name: 'room-cleaning',
  component: RoomCleaningPage,
  meta: { permission: 'nursing.note' },
},
```

`app/menu.ts` (same name, path and permission):

```ts
{
  name: 'room-cleaning',
  path: '/room-cleaning',
  labelKey: 'menu.roomCleaning',
  permission: 'nursing.note',
},
```

`app/roles.test.ts`: `nursing.note` is held by DOCTOR and NURSE, so `m.roomCleaning` goes after `m.beds` in both expected menus. Without this, two tests fail.

## 5. Locale keys (all three files)

`locales/en.json` (merge):

```json
{
  "menu": {
    "roomCleaning": "Room cleaning"
  },
  "roomCleaning": {
    "log": {
      "title": "Room cleaning log",
      "ward": "Ward",
      "note": "Note",
      "save": "Record cleaning",
      "saved": "Saved.",
      "offline": "You are offline. A cleaning cannot be recorded until the connection is back.",
      "empty": "Nothing recorded yet.",
      "recordedAt": "When",
      "recordedBy": "Recorded by",
      "previous": "Previous",
      "next": "Next"
    }
  }
}
```

`locales/si.json` (merge):

```json
{
  "menu": {
    "roomCleaning": "කාමර පිරිසිදු කිරීම"
  },
  "roomCleaning": {
    "log": {
      "title": "කාමර පිරිසිදු කිරීමේ සටහන",
      "ward": "වාට්ටුව",
      "note": "සටහන",
      "save": "පිරිසිදු කිරීම සටහන් කරන්න",
      "saved": "සුරැකිණි.",
      "offline": "ඔබ නොබැඳිව සිටී. සම්බන්ධතාවය නැවත ලැබෙන තුරු පිරිසිදු කිරීමක් සටහන් කළ නොහැක.",
      "empty": "තවම කිසිවක් සටහන් කර නැත.",
      "recordedAt": "වේලාව",
      "recordedBy": "සටහන් කළේ",
      "previous": "පෙර",
      "next": "ඊළඟ"
    }
  }
}
```

`locales/ta.json` (merge):

```json
{
  "menu": {
    "roomCleaning": "அறை சுத்தம்"
  },
  "roomCleaning": {
    "log": {
      "title": "அறை சுத்தப் பதிவேடு",
      "ward": "வார்டு",
      "note": "குறிப்பு",
      "save": "சுத்தம் செய்ததைப் பதிவுசெய்",
      "saved": "சேமிக்கப்பட்டது.",
      "offline": "நீங்கள் இணைப்பில் இல்லை. இணைப்பு திரும்பும் வரை சுத்தம் செய்ததைப் பதிவுசெய்ய முடியாது.",
      "empty": "இதுவரை எதுவும் பதிவாகவில்லை.",
      "recordedAt": "எப்போது",
      "recordedBy": "பதிவுசெய்தவர்",
      "previous": "முந்தையது",
      "next": "அடுத்தது"
    }
  }
}
```
