import axios, { type AxiosInstance } from 'axios'
import { ApiRequestError, NETWORK_ERROR, UNKNOWN_ERROR, isApiError } from './apiError'

/** Returns the current access token, or null when nobody is signed in. */
export type AccessTokenProvider = () => string | null

export function createHttpClient(
  baseURL: string,
  getAccessToken: AccessTokenProvider = () => null,
): AxiosInstance {
  const client = axios.create({ baseURL })

  client.interceptors.request.use((config) => {
    const token = getAccessToken()
    if (token) config.headers.set('Authorization', `Bearer ${token}`)
    return config
  })

  client.interceptors.response.use(
    (response) => response,
    (error: unknown) => {
      if (!axios.isAxiosError(error)) return Promise.reject(error)
      if (!error.response) return Promise.reject(new ApiRequestError(0, NETWORK_ERROR))
      const { status, data } = error.response
      return Promise.reject(new ApiRequestError(status, isApiError(data) ? data : UNKNOWN_ERROR))
    },
  )

  return client
}
