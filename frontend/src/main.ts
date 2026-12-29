import '@fontsource/noto-sans-sinhala/400.css'
import '@fontsource/noto-sans-sinhala/700.css'
import '@fontsource/noto-sans-tamil/400.css'
import '@fontsource/noto-sans-tamil/700.css'
import '@mdi/font/css/materialdesignicons.css'
import { createPinia } from 'pinia'
import { createApp } from 'vue'
import App from './app/App.vue'
import './app/styles.css'
import { createAppRouter } from './app/router'
import { createAppVuetify } from './app/vuetify'
import { createAppI18n } from './core/i18n'
import { registerServiceWorker } from './sw/register'

const i18n = createAppI18n()
document.documentElement.lang = i18n.global.locale.value

const router = createAppRouter()
// Wait for the first navigation (which may restore a saved session) so no screen flashes before sign-in.
const app = createApp(App).use(createPinia()).use(createAppVuetify()).use(i18n).use(router)
void router.isReady().then(() => app.mount('#app'))
registerServiceWorker()
