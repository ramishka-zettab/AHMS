// jsdom lacks the browser APIs Vuetify uses for layout.
class ResizeObserverStub {
  observe() {}
  unobserve() {}
  disconnect() {}
}
globalThis.ResizeObserver = ResizeObserverStub as unknown as typeof ResizeObserver

// Vuetify overlays (dialogs, menus) position themselves against the visual viewport, which jsdom lacks.
Object.defineProperty(globalThis, 'visualViewport', {
  configurable: true,
  value: Object.assign(new EventTarget(), {
    width: 1024,
    height: 768,
    offsetLeft: 0,
    offsetTop: 0,
  }),
})
