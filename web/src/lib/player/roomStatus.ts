/** How long the room readout stays up after the room, the viewers, or the ready count changes. */
export const ROOM_STATUS_HOLD_MS = 4_000;

export interface RoomStatusStep {
  seen: string;
  until: number;
  show: boolean;
}

/**
 * The room readout stays hidden until [next] differs from [seen]. The first cue (`seen === null`) is remembered
 * and not shown, so opening the player does not flash the current room.
 */
export function roomStatusStep(seen: string | null, next: string, now: number, until: number, hold = ROOM_STATUS_HOLD_MS): RoomStatusStep {
  if (seen === null) return { seen: next, until, show: false };
  if (seen !== next) {
    const end = now + hold;
    return { seen: next, until: end, show: true };
  }
  return { seen, until, show: now < until };
}

/** What the player compares. Ping is left out so a changing round trip does not keep the readout up. */
export function roomStatusKey(status: string, room: string, watching: number, ready: number): string {
  return `${status}|${room}|${watching}|${ready}`;
}
