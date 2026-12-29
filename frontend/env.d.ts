/// <reference types="vite/client" />

/** Base URL of the backend API, injected by vite.config.ts from API_BASE_URL. Empty means same origin. */
declare const __API_BASE_URL__: string

/** True on the dev server, in tests and in the kill test's build: adds the offline sample screen (AHMS-156). */
declare const __OFFLINE_SAMPLE__: boolean
