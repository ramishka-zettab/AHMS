<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { isLocaleCode } from '../../core/i18n'
import { formatDateTime } from '../../core/i18n/formats'
import { useOnline } from '../../core/useOnline'
import { createReferenceDataApi, type ReferenceDataApi } from '../reference-data/api'
import { useReferenceList } from '../reference-data/useReferenceList'
import { errorKey, fieldErrorKeys } from '../settings/formatError'
import { createUsersApi, type UsersApi } from './api'
import {
  STATUSES,
  type AssignableRole,
  type ResetLink,
  type User,
  type UserStatus,
  type UserSummary,
} from './types'

const props = defineProps<{ api?: UsersApi; refApi?: ReferenceDataApi }>()
const api = props.api ?? createUsersApi()
const { t, te, locale } = useI18n()
const auth = useAuthStore()
const online = useOnline()
const { options: disableReasons } = useReferenceList(
  'user_disable_reason',
  props.refApi ?? createReferenceDataApi(),
)

const users = ref<User[]>([])
const summary = ref<UserSummary | null>(null)
const roles = ref<AssignableRole[]>([])
const page = ref(0)
const pages = ref(1)
const filter = reactive({ role: '', status: '' })

type Action = 'add' | 'roles' | 'disable' | 'enable' | 'reset'
/** The one action being filled in; `add` has no user. */
const open = ref<{ action: Action; user: User | null } | null>(null)
const form = reactive({ name: '', email: '', roleIds: [] as number[], reason: '' })
/** A new one-time link, shown until the next action. */
const link = ref<{ user: string; signIn: string; url: string; expiresAt: string } | null>(null)
const copied = ref(false)
const busy = ref(false)
const errors = ref<string[]>([])

const cards = computed(() =>
  summary.value
    ? [
        { key: 'active', value: `${summary.value.active} / ${summary.value.total}` },
        { key: 'twoStep', value: `${summary.value.twoStepPercent}%` },
        { key: 'disabled', value: String(summary.value.disabled) },
        { key: 'admins', value: String(summary.value.admins) },
      ]
    : [],
)

const when = (at: string) => formatDateTime(at, isLocaleCode(locale.value) ? locale.value : 'en')
const reasonLabel = (code: string) =>
  disableReasons.value.find((o) => o.value === code)?.title ?? code
const restricted = (role: { id: number }) =>
  roles.value.some((r) => r.id === role.id && r.restricted)
const mayGive = (role: { id: number }) => auth.has('role.manage') || !restricted(role)
const canAssign = computed(() => auth.has('user.scope.assign'))
const mayChangeRoles = (user: User) => canAssign.value && (auth.has('role.manage') || !isSelf(user))
/** The server refuses these; the screen does not offer them. */
const mayTouch = (user: User) => user.roles.every(mayGive)
const isSelf = (user: User) => String(user.id) === auth.user?.id

function fail(error: unknown) {
  const fields = Object.values(fieldErrorKeys(error, te))
  errors.value = fields.length ? fields : [errorKey(error)]
}

async function load(toPage = page.value) {
  const [list, counts] = await Promise.all([
    api.list({
      role: filter.role ? Number(filter.role) : undefined,
      status: (filter.status || undefined) as UserStatus | undefined,
      page: toPage,
    }),
    api.summary(),
  ])
  users.value = list.items
  page.value = list.page
  pages.value = list.totalPages
  summary.value = counts
}

const show = (toPage: number) => load(toPage).catch(fail)

function start(action: Action, user: User | null = null) {
  errors.value = []
  link.value = null
  Object.assign(form, {
    name: '',
    email: '',
    roleIds: user?.roles.map((r) => r.id) ?? [],
    reason: '',
  })
  open.value = { action, user }
}

function handOver(user: User, fresh: ResetLink) {
  copied.value = false
  link.value = {
    user: user.displayName,
    signIn: user.username,
    // The part after # is not sent to any server.
    url: `${window.location.origin}/reset-password#token=${fresh.token}`,
    expiresAt: fresh.expiresAt,
  }
}

async function perform(action: Action, user: User | null) {
  if (action === 'add') {
    const added = await api.add(form.name.trim(), form.email.trim(), form.roleIds)
    handOver(added.user, added.link)
    return
  }
  const target = user as User
  if (action === 'roles') await api.changeRoles(target.id, form.roleIds, form.reason.trim())
  else if (action === 'disable') await api.disable(target.id, form.reason)
  else if (action === 'enable') {
    const enabled = await api.enable(target.id)
    handOver(enabled.user, enabled.link)
  } else handOver(target, await api.resetPassword(target.id))
}

async function submit() {
  const current = open.value
  if (!current || busy.value || !online.value) return
  busy.value = true
  errors.value = []
  try {
    await perform(current.action, current.user)
    open.value = null
    await load()
  } catch (error) {
    fail(error)
    // Someone else may have changed the user: show what is there now, and keep the message.
    await load().catch(() => {})
  } finally {
    busy.value = false
  }
}

async function copy() {
  if (!link.value) return
  try {
    await navigator.clipboard.writeText(link.value.url)
    copied.value = true
  } catch {
    copied.value = false // The link stays on screen to be copied by hand.
  }
}

onMounted(async () => {
  try {
    ;[roles.value] = await Promise.all([api.roles(), load(0)])
  } catch (error) {
    fail(error)
  }
})
</script>

<template>
  <h1 class="text-h4 mb-4">{{ t('users.title') }}</h1>
  <v-alert v-if="!online" type="warning" class="mb-4" data-test="offline">{{
    t('users.offline')
  }}</v-alert>
  <v-alert v-if="errors.length" type="error" class="mb-4" data-test="error">
    <p v-for="key in errors" :key="key">{{ t(key) }}</p>
  </v-alert>

  <div class="d-flex flex-wrap ga-4 mb-4" data-test="summary">
    <v-card v-for="card in cards" :key="card.key" class="pa-4" :data-test="`kpi-${card.key}`">
      <div class="text-caption">{{ t(`users.kpi.${card.key}`) }}</div>
      <div class="text-h5">{{ card.value }}</div>
    </v-card>
  </div>

  <v-card v-if="link" class="pa-4 mb-4" data-test="link">
    <h2 class="text-h6">{{ t('users.linkTitle', { name: link.user }) }}</h2>
    <p class="mb-2">{{ t('users.linkHint', { signIn: link.signIn, at: when(link.expiresAt) }) }}</p>
    <input class="users-input users-link" readonly :value="link.url" data-test="link-url" />
    <div class="d-flex ga-2 mt-2">
      <v-btn color="primary" data-test="copy-link" @click="copy">{{
        t(copied ? 'users.copied' : 'users.copy')
      }}</v-btn>
      <v-btn variant="text" data-test="close-link" @click="link = null">{{
        t('users.done')
      }}</v-btn>
    </div>
  </v-card>

  <v-card v-if="open" class="pa-4 mb-4">
    <form data-test="action-form" @submit.prevent="submit">
      <h2 class="text-h6 mb-2">
        {{ t(`users.action.${open.action}`) }}
        <span v-if="open.user">· {{ open.user.displayName }}</span>
      </h2>
      <template v-if="open.action === 'add'">
        <label class="users-field">
          {{ t('users.name') }}
          <input v-model="form.name" class="users-input" maxlength="200" data-test="name" />
        </label>
        <label class="users-field">
          {{ t('users.email') }}
          <input
            v-model="form.email"
            class="users-input"
            type="email"
            maxlength="100"
            data-test="email"
          />
        </label>
      </template>
      <fieldset v-if="open.action === 'add' || open.action === 'roles'" class="users-roles mb-2">
        <legend>{{ t('users.roles') }}</legend>
        <label v-for="role in roles" :key="role.id" class="mr-4">
          <input
            v-model="form.roleIds"
            type="checkbox"
            :value="role.id"
            :disabled="!mayGive(role)"
            :data-test="`give-${role.id}`"
          />
          {{ role.name }}
        </label>
      </fieldset>
      <label v-if="open.action === 'roles'" class="users-field">
        {{ t('users.reason') }}
        <input v-model="form.reason" class="users-input" maxlength="200" data-test="reason" />
      </label>
      <label v-if="open.action === 'disable'" class="users-field">
        {{ t('users.reason') }}
        <select v-model="form.reason" class="users-input" data-test="disable-reason">
          <option value="">{{ t('users.choose') }}</option>
          <option v-for="option in disableReasons" :key="option.value" :value="option.value">
            {{ option.title }}
          </option>
        </select>
      </label>
      <p v-if="['disable', 'enable', 'reset'].includes(open.action)" class="mb-2">
        {{ t(`users.confirm.${open.action}`) }}
      </p>
      <div class="d-flex ga-2">
        <v-btn
          type="submit"
          color="primary"
          :loading="busy"
          :disabled="!online"
          data-test="confirm"
          >{{ t(`users.action.${open.action}`) }}</v-btn
        >
        <v-btn variant="text" :disabled="busy" data-test="cancel" @click="open = null">{{
          t('users.cancel')
        }}</v-btn>
      </div>
    </form>
  </v-card>

  <v-card class="pa-4">
    <div class="d-flex flex-wrap ga-4 align-center mb-3">
      <label>
        {{ t('users.role') }}
        <select v-model="filter.role" class="users-input" data-test="filter-role" @change="show(0)">
          <option value="">{{ t('users.all') }}</option>
          <option v-for="role in roles" :key="role.id" :value="String(role.id)">
            {{ role.name }}
          </option>
        </select>
      </label>
      <label>
        {{ t('users.status') }}
        <select
          v-model="filter.status"
          class="users-input"
          data-test="filter-status"
          @change="show(0)"
        >
          <option value="">{{ t('users.all') }}</option>
          <option v-for="status in STATUSES" :key="status" :value="status">
            {{ t(`users.statuses.${status}`) }}
          </option>
        </select>
      </label>
      <v-spacer />
      <v-btn
        v-if="canAssign"
        color="primary"
        :disabled="!online || busy"
        data-test="add"
        @click="start('add')"
        >{{ t('users.action.add') }}</v-btn
      >
    </div>
    <v-table density="compact" class="users-table">
      <thead>
        <tr>
          <th>{{ t('users.name') }}</th>
          <th>{{ t('users.roles') }}</th>
          <th>{{ t('users.signInName') }}</th>
          <th>{{ t('users.lastSignIn') }}</th>
          <th>{{ t('users.twoStep') }}</th>
          <th>{{ t('users.status') }}</th>
          <th></th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="user in users" :key="user.id" :data-test="`user-${user.id}`">
          <td>{{ user.displayName }}</td>
          <td>{{ user.roles.map((r) => r.name).join(', ') }}</td>
          <td class="users-sign-in">{{ user.username }}</td>
          <td>{{ user.lastSignInAt ? when(user.lastSignInAt) : t('users.never') }}</td>
          <td>{{ t(user.mfaEnabled ? 'users.on' : 'users.notSetUp') }}</td>
          <td>
            {{ t(`users.statuses.${user.status}`) }}
            <div v-if="user.disabledReason" class="text-caption">
              {{ reasonLabel(user.disabledReason) }}
            </div>
          </td>
          <td>
            <div class="d-flex flex-wrap">
              <template v-if="mayTouch(user)">
                <template v-if="user.status !== 'DISABLED'">
                  <v-btn
                    v-if="mayChangeRoles(user)"
                    variant="text"
                    size="small"
                    :disabled="!online || busy"
                    :data-test="`roles-${user.id}`"
                    @click="start('roles', user)"
                    >{{ t('users.action.roles') }}</v-btn
                  >
                  <v-btn
                    variant="text"
                    size="small"
                    :disabled="!online || busy"
                    :data-test="`reset-${user.id}`"
                    @click="start('reset', user)"
                    >{{ t('users.action.reset') }}</v-btn
                  >
                  <v-btn
                    v-if="!isSelf(user)"
                    variant="text"
                    size="small"
                    :disabled="!online || busy"
                    :data-test="`disable-${user.id}`"
                    @click="start('disable', user)"
                    >{{ t('users.action.disable') }}</v-btn
                  >
                </template>
                <v-btn
                  v-else
                  variant="text"
                  size="small"
                  :disabled="!online || busy"
                  :data-test="`enable-${user.id}`"
                  @click="start('enable', user)"
                  >{{ t('users.action.enable') }}</v-btn
                >
              </template>
            </div>
          </td>
        </tr>
      </tbody>
    </v-table>
    <div v-if="pages > 1" class="d-flex ga-2 mt-2">
      <v-btn variant="text" :disabled="page === 0" @click="show(page - 1)">{{
        t('users.previous')
      }}</v-btn>
      <v-btn variant="text" :disabled="page >= pages - 1" @click="show(page + 1)">{{
        t('users.next')
      }}</v-btn>
    </div>
    <p class="text-caption mt-2">{{ t('users.neverDeleted') }}</p>
  </v-card>
</template>

<style scoped>
.users-field {
  display: block;
  max-width: 480px;
  margin-bottom: 8px;
}
.users-field .users-input {
  display: block;
  width: 100%;
  margin-left: 0;
}
.users-roles {
  border: 0;
}
.users-link {
  width: 100%;
}
.users-input.users-link {
  margin-left: 0;
}
.users-input {
  border: 1px solid rgb(var(--v-border-color), 0.4);
  border-radius: 4px;
  padding: 4px 8px;
  margin-left: 8px;
  background: rgb(var(--v-theme-surface));
  color: inherit;
}
.users-table :deep(th),
.users-table :deep(td) {
  padding-inline: 6px !important;
}
.users-sign-in {
  overflow-wrap: anywhere;
  min-width: 140px;
}
</style>
