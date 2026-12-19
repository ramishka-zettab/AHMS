const ACTIVITY_EVENTS = ['pointerdown', 'pointermove', 'keydown', 'wheel', 'touchstart'] as const

/** Calls `onIdle` once when nothing was touched for `timeoutMs`. Any activity restarts the countdown. */
export class IdleTimer {
  private handle: ReturnType<typeof setTimeout> | null = null
  private readonly reset = () => this.arm()

  constructor(
    private readonly timeoutMs: number,
    private readonly onIdle: () => void,
  ) {}

  start() {
    for (const name of ACTIVITY_EVENTS) window.addEventListener(name, this.reset, { passive: true })
    this.arm()
  }

  stop() {
    for (const name of ACTIVITY_EVENTS) window.removeEventListener(name, this.reset)
    if (this.handle !== null) clearTimeout(this.handle)
    this.handle = null
  }

  private arm() {
    if (this.handle !== null) clearTimeout(this.handle)
    this.handle = setTimeout(() => {
      this.handle = null
      this.onIdle()
    }, this.timeoutMs)
  }
}
