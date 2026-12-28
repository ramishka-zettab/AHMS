<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'
import { IdleTimer } from '../../core/auth/idleLock'
import { useAuthStore } from '../../core/auth/authStore'
import { DEFAULT_IDLE_TIMEOUT_SECONDS } from '../../core/auth/session'
import { MENU, toRoute } from '../menu'
import ConnectionPill from './ConnectionPill.vue'
import GlobalSearch from './GlobalSearch.vue'
import LanguageSwitcher from './LanguageSwitcher.vue'
import LockOverlay from './LockOverlay.vue'
import UserMenu from './UserMenu.vue'

const { t } = useI18n()
const auth = useAuthStore()
const router = useRouter()
const items = computed(() => MENU.filter((item) => !item.permission || auth.has(item.permission)))

const SECONDS = 1000
const idleTimeoutMs = computed(
  () => (auth.user?.idleTimeoutSeconds ?? DEFAULT_IDLE_TIMEOUT_SECONDS) * SECONDS,
)
const idle = new IdleTimer(idleTimeoutMs.value, () => auth.lock())

// The server ends a session it has not heard from for the idle timeout, and it cannot see typing. So the
// session is renewed after activity, often enough that an active user is never refused.
const RENEWALS_PER_TIMEOUT = 3
let keepAlive: ReturnType<typeof setInterval> | undefined

function renewIfActive() {
  idle.expireIfDue()
  if (auth.isSignedIn && !auth.locked && idle.lastActivityAt > auth.renewedAt) void auth.refresh()
}

function startKeepAlive() {
  clearInterval(keepAlive)
  keepAlive = setInterval(renewIfActive, idleTimeoutMs.value / RENEWALS_PER_TIMEOUT)
}

watch(idleTimeoutMs, (timeoutMs) => {
  if (!auth.isSignedIn) return
  idle.setTimeoutMs(timeoutMs)
  renewIfActive()
  startKeepAlive()
})
// Signing out, or a session that can no longer be renewed, leads back to the sign-in page.
watch(
  () => auth.isSignedIn,
  (signedIn) => {
    if (!signedIn) void router.push({ name: 'login' })
  },
)
onMounted(() => {
  idle.start()
  startKeepAlive()
})
onBeforeUnmount(() => {
  idle.stop()
  clearInterval(keepAlive)
})
</script>

<template>
  <v-app>
    <v-app-bar flat border>
      <v-app-bar-title>{{ t('app.name') }}</v-app-bar-title>
      <GlobalSearch class="mr-4" />
      <ConnectionPill class="mr-4" />
      <LanguageSwitcher class="mr-4" />
      <UserMenu />
    </v-app-bar>
    <v-navigation-drawer permanent width="220">
      <v-list nav>
        <v-list-item
          v-for="item in items"
          :key="item.name"
          :to="toRoute(item)"
          :title="t(item.labelKey)"
        />
      </v-list>
    </v-navigation-drawer>
    <v-main>
      <v-container fluid>
        <router-view />
      </v-container>
    </v-main>
    <LockOverlay />
  </v-app>
</template>
