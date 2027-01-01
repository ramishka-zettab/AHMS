import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'

export type WardType = 'PAYING' | 'NON_PAYING'
export type BedState = 'FREE' | 'RESERVED' | 'OCCUPIED' | 'CLEANING' | 'BLOCKED'

export interface BedChange {
  /** What the person saw; the server refuses the change when the bed is no longer so. */
  from: BedState
  to: BedState
  reason: string | null
  /** The mark of the state they saw, so that a change never lands on a later state that only looks the same. */
  seen: string
  /** Names the new state; the same change sent again carries the same one. */
  mark: string
}

export interface SetupBed {
  id: number
  bedNo: string
  state: BedState
  reason: string | null
  mark: string
  active: boolean
  version: number
}
export interface SetupRoom {
  id: number
  roomNo: string
  airConditioned: boolean
  active: boolean
  version: number
  beds: SetupBed[]
}
export interface SetupWard {
  id: number
  code: string
  name: string
  wardType: WardType
  sexCode: string | null
  active: boolean
  version: number
  rooms: SetupRoom[]
}
export type WardInput = Omit<SetupWard, 'id' | 'version' | 'rooms'>
export type RoomInput = Omit<SetupRoom, 'id' | 'version' | 'beds'>
export type BedInput = Pick<SetupBed, 'bedNo' | 'active'>

export interface BoardBed {
  id: number
  roomNo: string
  airConditioned: boolean
  bedNo: string
  state: BedState
  reason: string | null
  mark: string
  /** `days` is null while no discharge is expected. */
  patient: { pid: string; name: string; day: number; days: number | null } | null
}
export interface BoardWard {
  code: string
  name: string
  wardType: WardType
  sexCode: string | null
  beds: BoardBed[]
}
export interface BedBoard {
  /** False when the user may see only which beds are available. */
  patients: boolean
  canChange: boolean
  /** When it was so. */
  asOf: string
  wards: BoardWard[]
}

const BASE = '/api/v1/ipd'

export function createIpdApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    async wards(): Promise<SetupWard[]> {
      return (await client.get<SetupWard[]>(`${BASE}/wards`)).data
    },
    async addWard(ward: WardInput): Promise<void> {
      await client.post(`${BASE}/wards`, ward)
    },
    async changeWard(id: number, ward: WardInput, version: number): Promise<void> {
      await client.put(`${BASE}/wards/${id}`, { ...ward, version })
    },
    async addRoom(wardId: number, room: RoomInput): Promise<void> {
      await client.post(`${BASE}/wards/${wardId}/rooms`, room)
    },
    async changeRoom(id: number, room: RoomInput, version: number): Promise<void> {
      await client.put(`${BASE}/rooms/${id}`, { ...room, version })
    },
    async addBed(roomId: number, bed: BedInput): Promise<void> {
      await client.post(`${BASE}/rooms/${roomId}/beds`, bed)
    },
    async changeBed(id: number, bed: BedInput, version: number): Promise<void> {
      await client.put(`${BASE}/beds/${id}`, { ...bed, version })
    },
    /** Setup: blocks or unblocks. */
    async setUpState(id: number, change: BedChange): Promise<void> {
      await client.post(`${BASE}/beds/${id}/state`, change)
    },
    async board(): Promise<BedBoard> {
      return (await client.get<BedBoard>(`${BASE}/bed-board`)).data
    },
    async changeState(id: number, change: BedChange): Promise<void> {
      await client.post(`${BASE}/bed-board/beds/${id}/state`, change)
    },
  }
}

export type IpdApi = ReturnType<typeof createIpdApi>
