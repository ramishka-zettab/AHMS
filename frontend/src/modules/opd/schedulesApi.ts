import type { AxiosInstance } from 'axios'
import { createAppHttpClient } from '../../core/config'

const BASE = '/api/v1/opd'

export interface Session {
  id: number
  start: string
  end: string
}

export interface ScheduleDay {
  date: string
  onLeave: boolean
  booked: number
  sessions: Session[]
}

export interface ScheduleDoctor {
  doctorId: number
  name: string
  title: string | null
  room: string | null
  registrationNumber: string
  days: ScheduleDay[]
}

export interface UpcomingLeave {
  id: number
  doctorId: number
  doctorName: string
  from: string
  to: string
  reason: string
  toMove: number
}

export interface WeekSchedule {
  weekStart: string
  today: string
  doctors: ScheduleDoctor[]
  upcomingLeave: UpcomingLeave[]
}

export interface SessionRequest {
  weekday: number
  start: string
  end: string
}

export interface LeaveRequest {
  from: string
  to: string
  reason: string
}

export function createSchedulesApi(client: AxiosInstance = createAppHttpClient()) {
  return {
    async week(): Promise<WeekSchedule> {
      return (await client.get<WeekSchedule>(`${BASE}/schedules/week`)).data
    },
    async addSession(doctorId: number, body: SessionRequest): Promise<Session> {
      return (await client.post<Session>(`${BASE}/doctors/${doctorId}/sessions`, body)).data
    },
    async removeSession(sessionId: number): Promise<void> {
      await client.delete(`${BASE}/sessions/${sessionId}`)
    },
    async cancelLeave(leaveId: number): Promise<void> {
      await client.delete(`${BASE}/leave/${leaveId}`)
    },
    async addLeave(doctorId: number, body: LeaveRequest): Promise<{ id: number; toMove: number }> {
      return (
        await client.post<{ id: number; toMove: number }>(`${BASE}/doctors/${doctorId}/leave`, body)
      ).data
    },
  }
}

export type SchedulesApi = ReturnType<typeof createSchedulesApi>
