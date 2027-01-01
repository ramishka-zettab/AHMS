import { describe, expect, it } from 'vitest'
import type { BedBoard, BedState, BoardBed } from './api'
import { actionKey, byNumber, figures, needsReason, withChanges } from './beds'

const bed = (id: number, state: BedState, over: Partial<BoardBed> = {}): BoardBed => ({
  id,
  roomNo: '1',
  airConditioned: false,
  bedNo: String(id),
  state,
  reason: null,
  mark: `mark-${id}`,
  patient: null,
  ...over,
})
const board = (paying: BoardBed[], shared: BoardBed[] = []): BedBoard => ({
  patients: true,
  canChange: true,
  asOf: '2027-01-04T04:00:00Z',
  wards: [
    { code: 'P', name: 'P', wardType: 'PAYING', sexCode: null, beds: paying },
    { code: 'N', name: 'N', wardType: 'NON_PAYING', sexCode: 'MALE', beds: shared },
  ],
})

describe('beds', () => {
  it('counts the figures over every ward shown', () => {
    const wards = board(
      [bed(1, 'FREE'), bed(2, 'OCCUPIED'), bed(3, 'BLOCKED')],
      [bed(4, 'FREE'), bed(5, 'FREE'), bed(6, 'CLEANING')],
    ).wards
    expect(figures(wards)).toEqual({
      occupiedPercent: 17,
      freePaying: 1,
      freeNonPaying: 2,
      cleaning: 1,
    })
    expect(figures([]).occupiedPercent).toBe(0)
  })

  it('puts 2 before 10', () => {
    expect(['10', '2', 'K-10', 'k-9'].sort(byNumber)).toEqual(['2', '10', 'k-9', 'K-10'])
    const sorted = withChanges(
      board([bed(1, 'FREE', { roomNo: '10' }), bed(2, 'FREE', { roomNo: '9' })]),
      [],
    )
    expect(sorted.wards[0]!.beds.map((b) => b.roomNo)).toEqual(['9', '10'])
  })

  it('shows the last of the changes saved here', () => {
    const shown = withChanges(board([bed(1, 'FREE'), bed(2, 'FREE')]), [
      { bedId: 1, from: 'FREE', to: 'BLOCKED', reason: 'Broken', seen: 'mark-1', mark: 'a' },
      { bedId: 1, from: 'BLOCKED', to: 'FREE', reason: 'Repaired', seen: 'a', mark: 'b' },
      { bedId: 2, from: 'FREE', to: 'RESERVED', reason: 'Test', seen: 'mark-2', mark: 'c' },
    ]).wards[0]!.beds
    expect(shown[0]).toMatchObject({ state: 'FREE', reason: null, mark: 'b', waiting: true })
    expect(shown[1]).toMatchObject({ state: 'RESERVED', reason: 'Test', waiting: true })
  })

  it('asks for a reason to reserve, block and unblock only', () => {
    expect(needsReason('FREE', 'RESERVED')).toBe(true)
    expect(needsReason('CLEANING', 'BLOCKED')).toBe(true)
    expect(needsReason('BLOCKED', 'FREE')).toBe(true)
    expect(needsReason('CLEANING', 'FREE')).toBe(false)
    expect(needsReason('RESERVED', 'FREE')).toBe(false)
    expect(actionKey('CLEANING', 'FREE')).toBe('beds.action.CLEANED')
    expect(actionKey('BLOCKED', 'FREE')).toBe('beds.action.UNBLOCK')
  })
})
