import type { Plugin } from 'vite'

export function writeServiceWorker(outDir: string): Promise<void>
export function serviceWorker(): Plugin
