<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'
import { useDisplay } from 'vuetify'
import { IdleTimer } from '../../core/auth/idleLock'
import { useAuthStore } from '../../core/auth/authStore'
import { DEFAULT_IDLE_TIMEOUT_SECONDS } from '../../core/auth/session'
import { useLocalStatusRefresh } from '../../core/offline/useLocalStatusRefresh'
import { MENU, toRoute } from '../menu'
import ConnectionPill from './ConnectionPill.vue'
import GlobalSearch from './GlobalSearch.vue'
import LanguageSwitcher from './LanguageSwitcher.vue'
import LockOverlay from './LockOverlay.vue'
import NeedsConnection from './NeedsConnection.vue'
import StoreKeyPrompt from './StoreKeyPrompt.vue'
import UploadOverdueBanner from './UploadOverdueBanner.vue'
import UserMenu from './UserMenu.vue'

const { t } = useI18n()
const auth = useAuthStore()
const router = useRouter()
const items = computed(() =>
  MENU.filter((item) => [item.permission, item.alsoNeeds].every((key) => !key || auth.has(key))),
)
useLocalStatusRefresh()
// On a narrow screen the side menu would squeeze the page, so it lies over it and starts closed.
const { smAndDown: narrow, xs: phone } = useDisplay()
// null leaves open or closed to the drawer: open when it sits beside the page, closed when it lies over it.
const menuOpen = ref<boolean | null>(null)

const SECONDS = 1000
const idleTimeoutMs = computed(
  () => (auth.user?.idleTimeoutSeconds ?? DEFAULT_IDLE_TIMEOUT_SECONDS) * SECONDS,
)
const idle = new IdleTimer(idleTimeoutMs.value, () => auth.lock(), renewIfDue)

// The server ends a session it has not heard from for the idle timeout, and it cannot see typing. So the
// session is renewed after activity: right away when the last renewal is a third of the timeout ago, otherwise at
// the next tick. Ticks alone are not enough: the third one after a renewal comes when the session is just over.
const RENEWALS_PER_TIMEOUT = 3
// While the server gives no answer, activity (every mouse movement) asks again only this often.
const RETRY_MS = 10 * SECONDS
let lastTryAt = 0
// The activity may be the key or click that reloads the page. Then the answer would be lost, and the reloaded
// page would send a used refresh token, which ends the session. So wait a moment, and stop if the page leaves.
const RENEW_DELAY_MS = 500
let renewSoon: ReturnType<typeof setTimeout> | undefined

function cancelRenewSoon() {
  clearTimeout(renewSoon)
  renewSoon = undefined
}
let keepAlive: ReturnType<typeof setInterval> | undefined

function renewIfActive() {
  cancelRenewSoon()
  idle.expireIfDue()
  if (auth.hasRunOut()) auth.lock(false, 'ended')
  if (!auth.isSignedIn || auth.locked || idle.lastActivityAt <= auth.renewedAt) return
  lastTryAt = Date.now()
  void auth.refresh()
}

function renewIfDue() {
  const now = Date.now()
  if (renewSoon !== undefined || auth.locked) return
  if (now - auth.renewedAt < idleTimeoutMs.value / RENEWALS_PER_TIMEOUT) return
  if (now - lastTryAt >= RETRY_MS) renewSoon = setTimeout(renewIfActive, RENEW_DELAY_MS)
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
  idle.start(auth.renewedAt || undefined)
  startKeepAlive()
  window.addEventListener('beforeunload', cancelRenewSoon)
})
onBeforeUnmount(() => {
  window.removeEventListener('beforeunload', cancelRenewSoon)
  cancelRenewSoon()
  idle.stop()
  clearInterval(keepAlive)
})
</script>

<template>
  <v-app>
    <v-app-bar flat border>
      <v-app-bar-nav-icon
        v-if="narrow"
        data-test="menu-toggle"
        :aria-label="t('shell.menu')"
        :aria-expanded="!!menuOpen"
        @click="menuOpen = !menuOpen"
      />
      <v-app-bar-title v-if="!narrow">{{ t('app.name') }}</v-app-bar-title>
      <!-- A narrow bar has no room for the app name: the patient search needs it. -->
      <GlobalSearch v-if="!phone" :class="narrow ? 'mr-2' : 'mr-4'" />
      <ConnectionPill :class="narrow ? 'ml-auto mr-2' : 'mr-4'" />
      <LanguageSwitcher v-if="!phone" :class="narrow ? 'mr-2' : 'mr-4'" />
      <UserMenu />
      <!-- On a phone the search would be a sliver beside the rest, so it has a row of its own. -->
      <template v-if="phone" #extension>
        <GlobalSearch class="mx-4" />
      </template>
    </v-app-bar>
    <v-navigation-drawer v-model="menuOpen" :permanent="!narrow" :temporary="narrow" width="220">
      <!-- On a phone the top bar has no room for these. -->
      <template v-if="phone" #prepend>
        <LanguageSwitcher class="ma-2" />
      </template>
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
        <UploadOverdueBanner />
        <router-view v-if="!auth.pageHeld" v-slot="{ Component, route }">
          <NeedsConnection v-if="route.meta.needsConnection" :key="String(route.name)">
            <component :is="Component" />
          </NeedsConnection>
          <component :is="Component" v-else />
        </router-view>
      </v-container>
    </v-main>
    <LockOverlay />
    <StoreKeyPrompt />
  </v-app>
</template>
