type Container = Pick<ServiceWorkerContainer, 'register'>

/**
 * Registers the worker in production builds only: on the dev server it would serve old files. A browser that has
 * none, or refuses it (plain HTTP), only loses opening the app without a connection.
 */
export function registerServiceWorker(
  production: boolean = import.meta.env.PROD,
  container: Container | undefined = navigator.serviceWorker,
) {
  if (!production || !container) return
  void container.register('/sw.js').catch(() => {})
}
