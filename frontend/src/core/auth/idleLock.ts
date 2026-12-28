const ACTIVITY_EVENTS = ['pointerdown', 'pointermove', 'keydown', 'wheel', 'touchstart'] as const

/** Calls `onIdle` once when nothing was touched for `timeoutMs`. Any activity restarts the countdown. */
export class IdleTimer {
  /** When the user last touched the computer; 0 until they do. */
  lastActivityAt = 0
  private countingFrom = 0
  private handle: ReturnType<typeof setTimeout> | null = null
  private readonly reset = () => {
    // Before the activity counts: after a sleep the countdown may be over although its timer has not run.
    this.expireIfDue()
    this.lastActivityAt = Date.now()
    this.arm()
    this.onActivity?.()
  }

  constructor(
    private timeoutMs: number,
    private readonly onIdle: () => void,
    private readonly onActivity?: () => void,
  ) {}

  /** The countdown starts from `from`, for example when the server last heard from the user. */
  start(from = Date.now()) {
    // Capture phase: a lock is in place before the screen's own handlers see the event.
    for (const name of ACTIVITY_EVENTS) {
      window.addEventListener(name, this.reset, { passive: true, capture: true })
    }
    this.arm(from)
  }

  stop() {
    for (const name of ACTIVITY_EVENTS) {
      window.removeEventListener(name, this.reset, { capture: true })
    }
    this.disarm()
  }

  /** Fires now if the timeout has passed by the clock, however late the timer is. */
  expireIfDue() {
    if (this.handle !== null && Date.now() - this.countingFrom >= this.timeoutMs) this.expire()
  }

  setTimeoutMs(timeoutMs: number) {
    this.timeoutMs = timeoutMs
    if (this.handle !== null) this.schedule(this.countingFrom + timeoutMs - Date.now())
  }

  private arm(from = Date.now()) {
    this.countingFrom = from
    this.schedule(from + this.timeoutMs - Date.now())
  }

  private schedule(delayMs: number) {
    this.disarm()
    this.handle = setTimeout(() => this.expire(), delayMs)
  }

  private disarm() {
    if (this.handle !== null) clearTimeout(this.handle)
    this.handle = null
  }

  private expire() {
    this.disarm()
    this.onIdle()
  }
}
