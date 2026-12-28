import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { IdleTimer } from './idleLock'

describe('idle timer', () => {
  beforeEach(() => vi.useFakeTimers())
  afterEach(() => vi.useRealTimers())

  it('fires once after the timeout with no activity', () => {
    const onIdle = vi.fn()
    const timer = new IdleTimer(60_000, onIdle)
    timer.start()
    vi.advanceTimersByTime(59_999)
    expect(onIdle).not.toHaveBeenCalled()
    vi.advanceTimersByTime(1)
    expect(onIdle).toHaveBeenCalledTimes(1)
    vi.advanceTimersByTime(600_000)
    expect(onIdle).toHaveBeenCalledTimes(1)
    timer.stop()
  })

  it('restarts the countdown on activity', () => {
    const onIdle = vi.fn()
    const timer = new IdleTimer(60_000, onIdle)
    timer.start()
    vi.advanceTimersByTime(50_000)
    window.dispatchEvent(new KeyboardEvent('keydown'))
    vi.advanceTimersByTime(50_000)
    expect(onIdle).not.toHaveBeenCalled()
    vi.advanceTimersByTime(10_000)
    expect(onIdle).toHaveBeenCalledTimes(1)
    timer.stop()
  })

  it('stops listening and counting after stop()', () => {
    const onIdle = vi.fn()
    const timer = new IdleTimer(1_000, onIdle)
    timer.start()
    timer.stop()
    vi.advanceTimersByTime(10_000)
    expect(onIdle).not.toHaveBeenCalled()
  })

  it('locks on the first activity after a sleep, before counting it as activity', () => {
    const onIdle = vi.fn()
    const timer = new IdleTimer(60_000, onIdle)
    timer.start()
    vi.setSystemTime(Date.now() + 3_600_000) // the computer slept: no timer has run yet
    window.dispatchEvent(new KeyboardEvent('keydown'))
    expect(onIdle).toHaveBeenCalledTimes(1)
    timer.stop()
  })

  it('has seen the activity before a screen handler that stops it', () => {
    const timer = new IdleTimer(60_000, vi.fn())
    timer.start()
    const button = document.body.appendChild(document.createElement('button'))
    button.addEventListener('keydown', (event) => event.stopPropagation())
    button.dispatchEvent(new KeyboardEvent('keydown', { bubbles: true }))
    expect(timer.lastActivityAt).toBe(Date.now())
    button.remove()
    timer.stop()
  })

  it('counts a new timeout from the last activity', () => {
    const onIdle = vi.fn()
    const timer = new IdleTimer(60_000, onIdle)
    timer.start()
    vi.advanceTimersByTime(20_000)
    timer.setTimeoutMs(30_000)
    vi.advanceTimersByTime(9_999)
    expect(onIdle).not.toHaveBeenCalled()
    vi.advanceTimersByTime(1)
    expect(onIdle).toHaveBeenCalledTimes(1)
    timer.stop()
  })
})
