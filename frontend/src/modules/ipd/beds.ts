import type { BedBoard, BedState, BoardWard } from './api'

/** The changes a person may make by hand, as the server allows them (`bed_state_change_step`). */
export const BY_HAND: Record<BedState, BedState[]> = {
  FREE: ['RESERVED', 'BLOCKED'],
  RESERVED: ['FREE', 'BLOCKED'],
  CLEANING: ['FREE', 'BLOCKED'],
  BLOCKED: ['FREE'],
  OCCUPIED: [],
}

/** Reserving, blocking and unblocking say why. */
export const needsReason = (from: BedState, to: BedState) => to !== 'FREE' || from === 'BLOCKED'

/** The message key of the button that makes the change. */
export function actionKey(from: BedState, to: BedState): string {
  if (to !== 'FREE') return `beds.action.${to}`
  if (from === 'CLEANING') return 'beds.action.CLEANED'
  return from === 'BLOCKED' ? 'beds.action.UNBLOCK' : 'beds.action.FREE'
}

/** "2" before "10", whatever the case. */
export const byNumber = (a: string, b: string) =>
  a.localeCompare(b, 'en', { numeric: true, sensitivity: 'base' })

export function figures(wards: BoardWard[]) {
  const beds = wards.flatMap((ward) => ward.beds.map((bed) => ({ ...bed, kind: ward.wardType })))
  const count = (wanted: (bed: (typeof beds)[number]) => boolean) => beds.filter(wanted).length
  return {
    occupiedPercent: beds.length
      ? Math.round((count((bed) => bed.state === 'OCCUPIED') * 100) / beds.length)
      : 0,
    freePaying: count((bed) => bed.state === 'FREE' && bed.kind === 'PAYING'),
    freeNonPaying: count((bed) => bed.state === 'FREE' && bed.kind === 'NON_PAYING'),
    cleaning: count((bed) => bed.state === 'CLEANING'),
  }
}

/** The change type the server knows, and what is saved for it on the ward's main computer. */
export const BED_STATE = 'ipd.bed-state'
export interface SavedChange {
  bedId: number
  from: BedState
  to: BedState
  reason: string | null
}
export type ShownBed = BoardWard['beds'][number] & { waiting?: boolean }
export type ShownBoard = Omit<BedBoard, 'wards'> & {
  wards: (Omit<BoardWard, 'beds'> & { beds: ShownBed[] })[]
}

/** The board with the changes saved here and not yet sent, in the order they were made. */
export function withChanges(board: BedBoard, changes: SavedChange[]): ShownBoard {
  const last = new Map(changes.map((change) => [change.bedId, change]))
  return {
    ...board,
    wards: board.wards.map((ward) => ({
      ...ward,
      beds: ward.beds
        .map((bed): ShownBed => {
          const change = last.get(bed.id)
          return change
            ? {
                ...bed,
                state: change.to,
                reason: change.to === 'FREE' ? null : change.reason,
                patient: null,
                waiting: true,
              }
            : bed
        })
        .sort((a, b) => byNumber(a.roomNo, b.roomNo) || byNumber(a.bedNo, b.bedNo)),
    })),
  }
}
