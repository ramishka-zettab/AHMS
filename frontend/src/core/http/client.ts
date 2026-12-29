import axios, { type AxiosInstance, type InternalAxiosRequestConfig } from 'axios'
import { ApiRequestError, NETWORK_ERROR, UNKNOWN_ERROR, isApiError } from './apiError'

declare module 'axios' {
  interface AxiosRequestConfig {
    /** Set on sign-in, refresh and sign-out calls: a 401 there is the answer, not a reason to refresh. */
    skipAuthRefresh?: boolean
  }
  interface InternalAxiosRequestConfig {
    /** Set once a request has been retried after a refresh, so it is never retried twice. */
    authRetried?: boolean
  }
}

/** Returns the current access token, or null when nobody is signed in. */
export type AccessTokenProvider = () => string | null

/** Gets a new access token (and stores it); null when the session cannot be renewed. */
export type TokenRefresher = () => Promise<string | null>

const UNAUTHORIZED = 401

/** The error body of a file request arrives as a Blob; null when it is not JSON. */
async function readJson(blob: Blob): Promise<unknown> {
  try {
    return JSON.parse(await blob.text())
  } catch {
    return null
  }
}

export function createHttpClient(
  baseURL: string,
  getAccessToken: AccessTokenProvider = () => null,
  refreshAccessToken?: TokenRefresher,
): AxiosInstance {
  const client = axios.create({ baseURL })
  // One refresh at a time: requests that fail together wait for the same answer.
  let refreshing: Promise<string | null> | null = null
  const refreshOnce = () => {
    refreshing ??= refreshAccessToken!().finally(() => {
      refreshing = null
    })
    return refreshing
  }

  client.interceptors.request.use((config) => {
    const token = getAccessToken()
    if (token) config.headers.set('Authorization', `Bearer ${token}`)
    return config
  })

  client.interceptors.response.use(
    (response) => response,
    async (error: unknown) => {
      if (!axios.isAxiosError(error)) throw error
      if (!error.response) throw new ApiRequestError(0, NETWORK_ERROR)
      const { status, data } = error.response
      const config = error.config as InternalAxiosRequestConfig | undefined
      if (
        status === UNAUTHORIZED &&
        refreshAccessToken &&
        config &&
        !config.skipAuthRefresh &&
        !config.authRetried
      ) {
        const token = await refreshOnce()
        if (token) {
          config.authRetried = true
          config.headers.set('Authorization', `Bearer ${token}`)
          return client.request(config)
        }
      }
      const body: unknown = data instanceof Blob ? await readJson(data) : data
      throw new ApiRequestError(status, isApiError(body) ? body : UNKNOWN_ERROR)
    },
  )

  return client
}
