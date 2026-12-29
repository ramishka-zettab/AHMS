import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'
import type { DeviceInfo } from '../../core/offline/device'

export function createDeviceApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    /** Registers this computer. The credential in the answer can be read only this once. */
    async register(info: DeviceInfo): Promise<{ credential: string }> {
      return (await client.post<{ credential: string }>('/api/v1/devices', info)).data
    },
  }
}

export type DeviceApi = ReturnType<typeof createDeviceApi>
