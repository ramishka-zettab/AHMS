<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '../../core/auth/authStore'
import { MENU } from '../menu'
import ConnectionPill from './ConnectionPill.vue'
import LanguageSwitcher from './LanguageSwitcher.vue'
import UserMenu from './UserMenu.vue'

const { t } = useI18n()
const auth = useAuthStore()
const items = computed(() => MENU.filter((item) => !item.permission || auth.has(item.permission)))
</script>

<template>
  <v-app>
    <v-app-bar flat border>
      <v-app-bar-title>{{ t('app.name') }}</v-app-bar-title>
      <ConnectionPill class="mr-4" />
      <LanguageSwitcher class="mr-4" />
      <UserMenu />
    </v-app-bar>
    <v-navigation-drawer permanent width="200">
      <v-list nav>
        <v-list-item
          v-for="item in items"
          :key="item.labelKey"
          :to="item.to"
          :title="t(item.labelKey)"
        />
      </v-list>
    </v-navigation-drawer>
    <v-main>
      <v-container fluid>
        <router-view />
      </v-container>
    </v-main>
  </v-app>
</template>
