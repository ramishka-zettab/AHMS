<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { errorKey, fieldErrorKeys, isConflict } from '../settings/formatError'
import { useOnline } from '../../core/useOnline'
import { createRolesApi, type RolesApi } from './api'
import {
  LEVELS,
  STORES,
  type GrantAccess,
  type Permission,
  type Role,
  type ScopeLevel,
  type UserScope,
} from './types'

const props = defineProps<{ api?: RolesApi }>()
const api = props.api ?? createRolesApi()
const { t, te } = useI18n()
const auth = useAuthStore()
const online = useOnline()
const canAssign = computed(() => auth.has('user.scope.assign'))

const roles = ref<Role[]>([])
const permissions = ref<Permission[]>([])
const users = ref<UserScope[]>([])
const userPage = ref(0)
const userPages = ref(1)

const noStores = () =>
  Object.fromEntries(STORES.map((code) => [code, 'NONE'])) as Record<string, ScopeLevel>
/** The role being edited; a null id is a new role. */
const form = ref<{
  id: number | null
  name: string
  grants: Record<string, GrantAccess | ''>
  stores: Record<string, ScopeLevel>
  lockVersion: number
} | null>(null)
const busy = ref(false)
/** Users whose store change is on its way. */
const savingScopes = ref(new Set<number>())
const saved = ref(false)
const errors = ref<string[]>([])

const areas = computed(() => [...new Set(permissions.value.map((p) => p.area))])
const inArea = (area: string) => permissions.value.filter((p) => p.area === area)
const areaName = (area: string) => (te(`roles.areas.${area}`) ? t(`roles.areas.${area}`) : area)

function fail(error: unknown) {
  const fields = Object.values(fieldErrorKeys(error, te))
  errors.value = fields.length ? fields : [errorKey(error)]
}

function edit(role: Role | null) {
  saved.value = false
  errors.value = []
  form.value = role
    ? {
        id: role.id,
        name: role.name,
        grants: { ...role.grants },
        stores: { ...role.stores },
        lockVersion: role.lockVersion,
      }
    : { id: null, name: '', grants: {}, stores: noStores(), lockVersion: 0 }
}

async function loadUsers(page: number) {
  const result = await api.userScopes(page)
  users.value = result.items
  userPage.value = result.page
  userPages.value = result.totalPages
}

async function load() {
  errors.value = []
  try {
    ;[roles.value, permissions.value] = await Promise.all([api.list(), api.permissions()])
    if (canAssign.value) await loadUsers(userPage.value)
  } catch (error) {
    fail(error)
  }
}

async function save() {
  const draft = form.value
  if (!draft || busy.value || !online.value) return
  busy.value = true
  saved.value = false
  errors.value = []
  const body = {
    name: draft.name.trim(),
    grants: Object.fromEntries(
      Object.entries(draft.grants).filter(([, access]) => access),
    ) as Record<string, GrantAccess>,
    stores: draft.stores,
    lockVersion: draft.lockVersion,
  }
  try {
    const role = draft.id === null ? await api.create(body) : await api.update(draft.id, body)
    await load()
    edit(role)
    saved.value = true
  } catch (error) {
    fail(error)
    // Someone else changed it: show what is there now, and keep the message.
    if (isConflict(error)) roles.value = await api.list().catch(() => roles.value)
  } finally {
    busy.value = false
  }
}

async function saveScope(user: UserScope, store: string, level: ScopeLevel) {
  errors.value = []
  savingScopes.value.add(user.userId)
  try {
    const updated = await api.saveUserScope(user.userId, { [store]: level })
    users.value = users.value.map((u) => (u.userId === updated.userId ? updated : u))
  } catch (error) {
    fail(error)
    await loadUsers(userPage.value).catch(() => {})
  } finally {
    savingScopes.value.delete(user.userId)
  }
}

const valueOf = (event: Event) => (event.target as HTMLSelectElement).value

onMounted(load)
</script>

<template>
  <h1 class="text-h4 mb-4">{{ t('roles.title') }}</h1>
  <v-alert v-if="!online" type="warning" class="mb-4" data-test="offline">{{
    t('roles.offline')
  }}</v-alert>
  <v-alert v-if="errors.length" type="error" class="mb-4" data-test="error">
    <p v-for="key in errors" :key="key">{{ t(key) }}</p>
  </v-alert>

  <div class="d-flex flex-wrap ga-2 mb-4">
    <v-btn
      v-for="role in roles"
      :key="role.id"
      :variant="form?.id === role.id ? 'flat' : 'outlined'"
      color="primary"
      :data-test="`role-${role.id}`"
      :disabled="busy"
      @click="edit(role)"
      >{{ role.name }}</v-btn
    >
    <v-btn data-test="new-role" :disabled="busy" @click="edit(null)">{{
      t('roles.newRole')
    }}</v-btn>
  </div>

  <v-card v-if="form" class="pa-4 mb-4">
    <form data-test="role-form" @submit.prevent="save">
      <v-text-field
        v-model="form.name"
        :label="t('roles.name')"
        maxlength="100"
        data-test="role-name"
      />
      <div class="d-flex flex-wrap ga-4 mb-4">
        <label v-for="store in STORES" :key="store">
          {{ t(`roles.stores.${store}`) }}
          <select v-model="form.stores[store]" class="roles-select" :data-test="`store-${store}`">
            <option v-for="level in LEVELS" :key="level" :value="level">
              {{ t(`roles.levels.${level}`) }}
            </option>
          </select>
        </label>
      </div>
      <fieldset v-for="area in areas" :key="area" class="roles-area mb-3">
        <legend class="text-subtitle-1">{{ areaName(area) }}</legend>
        <label v-for="permission in inArea(area)" :key="permission.key" class="roles-row">
          <span>{{ permission.description }}</span>
          <select
            class="roles-select"
            :value="form.grants[permission.key] ?? ''"
            :data-test="`grant-${permission.key}`"
            @change="form.grants[permission.key] = valueOf($event) as GrantAccess | ''"
          >
            <option value="">{{ t('roles.levels.NONE') }}</option>
            <option
              v-if="permission.limitable || form.grants[permission.key] === 'LIMITED'"
              value="LIMITED"
            >
              {{ t('roles.levels.LIMITED') }}
            </option>
            <option value="FULL">{{ t('roles.levels.FULL') }}</option>
          </select>
        </label>
      </fieldset>
      <p class="text-caption mb-3">{{ t('roles.applies') }}</p>
      <v-btn
        type="submit"
        color="primary"
        :loading="busy"
        :disabled="!online"
        data-test="save-role"
        >{{ t(form.id === null ? 'roles.create' : 'roles.save') }}</v-btn
      >
      <v-alert v-if="saved" type="success" class="mt-3" data-test="saved">{{
        t('roles.saved')
      }}</v-alert>
    </form>
  </v-card>

  <v-card class="pa-4 mb-4" data-test="data-scope">
    <h2 class="text-h6 mb-2">{{ t('roles.dataScope') }}</h2>
    <v-table density="compact">
      <thead>
        <tr>
          <th>{{ t('roles.role') }}</th>
          <th>{{ t('roles.canSee') }}</th>
          <th>{{ t('roles.cannotSee') }}</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="role in roles" :key="role.id">
          <td>{{ role.name }}</td>
          <td>{{ role.canSee ?? '—' }}</td>
          <td>{{ role.cannotSee ?? '—' }}</td>
        </tr>
      </tbody>
    </v-table>
  </v-card>

  <v-card v-if="canAssign" class="pa-4" data-test="user-scope">
    <h2 class="text-h6">{{ t('roles.userScope') }}</h2>
    <p class="text-caption mb-2">{{ t('roles.userScopeHint') }}</p>
    <v-table density="compact">
      <thead>
        <tr>
          <th>{{ t('roles.user') }}</th>
          <th>{{ t('roles.role') }}</th>
          <th v-for="store in STORES" :key="store">{{ t(`roles.stores.${store}`) }}</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="user in users" :key="user.userId">
          <td>{{ user.displayName }} ({{ user.username }})</td>
          <td>{{ user.roles.join(', ') }}</td>
          <td v-for="store in STORES" :key="store">
            <select
              class="roles-select"
              :value="user.own[store]"
              :disabled="!online || savingScopes.has(user.userId)"
              :aria-label="`${user.displayName} ${t(`roles.stores.${store}`)}`"
              :data-test="`scope-${user.userId}-${store}`"
              @change="saveScope(user, store, valueOf($event) as ScopeLevel)"
            >
              <option v-for="level in LEVELS" :key="level" :value="level">
                {{ t(`roles.levels.${level}`) }}
              </option>
            </select>
            <span v-if="user.fromRoles[store] !== 'NONE'" class="text-caption ml-2">
              {{ t('roles.fromRole', { level: t(`roles.levels.${user.fromRoles[store]}`) }) }}
            </span>
          </td>
        </tr>
      </tbody>
    </v-table>
    <div v-if="userPages > 1" class="d-flex ga-2 mt-2">
      <v-btn
        variant="text"
        :disabled="userPage === 0"
        @click="loadUsers(userPage - 1).catch(fail)"
        >{{ t('roles.previous') }}</v-btn
      >
      <v-btn
        variant="text"
        :disabled="userPage >= userPages - 1"
        @click="loadUsers(userPage + 1).catch(fail)"
        >{{ t('roles.next') }}</v-btn
      >
    </div>
  </v-card>
</template>

<style scoped>
.roles-area {
  border: 0;
}
.roles-row {
  display: flex;
  justify-content: space-between;
  gap: 16px;
  max-width: 640px;
  padding: 2px 0;
}
.roles-select {
  border: 1px solid rgb(var(--v-border-color), 0.4);
  border-radius: 4px;
  padding: 2px 8px;
  margin-left: 8px;
  background: rgb(var(--v-theme-surface));
  color: inherit;
}
</style>
