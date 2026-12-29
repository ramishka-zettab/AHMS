import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'
import type { VisitType } from '../queue/types'

const BASE = '/api/v1/opd'

export type CalendarSpan = 'DAY' | 'WEEK'

export type AppointmentStatus = 'BOOKED' | 'ARRIVED' | 'COMPLETED' | 'CANCELLED' | 'NO_SHOW'

export interface CalendarDoctor {
  doctorId: number
  name: string
  title: string | null
  room: string | null
}

export interface Appointment {
  id: number
  time: string
  patientId: number
  pid: string
  patientName: string
  visitType: VisitType
  status: AppointmentStatus
  reason: string | null
}

export interface CalendarColumn {
  doctorId: number
  date: string
  onLeave: boolean
  sessions: { start: string; end: string }[]
  freeSlots: string[]
  appointments: Appointment[]
}

export interface Calendar {
  today: string
  doctors: CalendarDoctor[]
  columns: CalendarColumn[]
}

export interface Slot {
  doctorId: number
  date: string
  time: string
}

export interface BookingRequest extends Slot {
  patientId: number
  visitType: VisitType
  typeReason: string | null
  reason: string | null
}

export function createAppointmentsApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    async calendar(date: string, view: CalendarSpan, doctorId: number | null): Promise<Calendar> {
      const params = { date, view, doctorId: doctorId ?? undefined }
      return (await client.get<Calendar>(`${BASE}/appointments/calendar`, { params })).data
    },
    async slots(doctorId: number, date: string): Promise<string[]> {
      const params = { date }
      return (await client.get<string[]>(`${BASE}/doctors/${doctorId}/slots`, { params })).data
    },
    async book(body: BookingRequest): Promise<{ id: number }> {
      return (await client.post<{ id: number }>(`${BASE}/appointments`, body)).data
    },
    async reschedule(id: number, body: Slot): Promise<void> {
      await client.put(`${BASE}/appointments/${id}/time`, body)
    },
    async cancel(id: number, reasonCode: string): Promise<void> {
      await client.post(`${BASE}/appointments/${id}/cancel`, { reasonCode })
    },
    async noShow(id: number): Promise<void> {
      await client.post(`${BASE}/appointments/${id}/no-show`)
    },
  }
}

export type AppointmentsApi = ReturnType<typeof createAppointmentsApi>
