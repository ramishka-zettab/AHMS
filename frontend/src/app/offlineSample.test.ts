// @vitest-environment node
import { describe, expect, it } from 'vitest'
import config from '../../vite.config'

// The sample screen registers a patient with a signed privacy notice, so it must not reach a deployment.
describe('offline sample screen', () => {
  const included = (command: 'serve' | 'build', mode: string) =>
    JSON.parse(String(config({ command, mode }).define?.__OFFLINE_SAMPLE__)) as boolean

  it.each([
    ['serve', 'development', true],
    ['serve', 'test', true],
    ['build', 'offline-test', true],
    ['build', 'production', false],
    ['build', 'staging', false],
    ['build', 'development', false],
  ] as const)('%s in mode %s: %s', (command, mode, expected) => {
    expect(included(command, mode)).toBe(expected)
  })
})
