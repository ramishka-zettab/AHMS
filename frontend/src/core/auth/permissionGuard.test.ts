import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it } from 'vitest'
import type { RouteLocationNormalized } from 'vue-router'
import { useAuthStore } from './authStore'
import { permissionGuard } from './permissionGuard'

const route = (permission?: string) => ({ meta: { permission } }) as RouteLocationNormalized

describe('permission guard', () => {
  beforeEach(() => setActivePinia(createPinia()))

  it('lets anyone open a route that needs no permission', () => {
    expect(permissionGuard(route())).toBe(true)
  })

  it('lets a user with the permission key in', () => {
    useAuthStore().permissions = ['patient.view']
    expect(permissionGuard(route('patient.view'))).toBe(true)
  })

  it('sends a user without the key to the no-access page', () => {
    useAuthStore().permissions = ['patient.create']
    expect(permissionGuard(route('patient.view'))).toEqual({ name: 'no-access' })
  })

  it('refuses everything that needs a key while nobody is signed in', () => {
    expect(permissionGuard(route('patient.view'))).toEqual({ name: 'no-access' })
  })
})
