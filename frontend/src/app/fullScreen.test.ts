import { flushPromises } from '@vue/test-utils'
import { beforeEach, describe, expect, it } from 'vitest'
import { useAuthStore } from '../core/auth/authStore'
import { mountApp, testUser } from '../test/mountApp'

describe('full-screen pages', () => {
  beforeEach(() => {
    sessionStorage.clear()
    document.body.innerHTML = ''
  })

  it('go to sign-in when the session ends', async () => {
    const { router, wrapper } = await mountApp(
      '/queue/display',
      testUser({ permissions: ['appointment.manage'] }),
    )
    useAuthStore().clear()
    await flushPromises()
    expect(router.currentRoute.value.name).toBe('login')
    wrapper.unmount()
  })
})
