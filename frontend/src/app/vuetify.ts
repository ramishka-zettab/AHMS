import 'vuetify/styles'
import { createVuetify } from 'vuetify'
import * as components from 'vuetify/components'
import * as directives from 'vuetify/directives'

// All components are registered: simplest for a skeleton. Tree-shaking can follow if bundle size matters.
export function createAppVuetify() {
  return createVuetify({ components, directives })
}
