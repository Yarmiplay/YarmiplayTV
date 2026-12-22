import { describe, expect, it } from "vitest";
import { roomStatusKey, roomStatusStep } from "./roomStatus";

describe("room status readout", () => {
  it("stays hidden until the room, the viewers, or the ready count changes", () => {
    const first = roomStatusStep(null, roomStatusKey("CONNECTED", "yarmiplay", 1, 0), 1_000, 0);
    expect(first.show).toBe(false);

    const joined = roomStatusStep(first.seen, roomStatusKey("CONNECTED", "yarmiplay", 2, 0), 2_000, first.until);
    expect(joined.show).toBe(true);
    expect(joined.until).toBe(6_000);

    const still = roomStatusStep(joined.seen, joined.seen, 5_000, joined.until);
    expect(still.show).toBe(true);

    const gone = roomStatusStep(joined.seen, joined.seen, 6_000, joined.until);
    expect(gone.show).toBe(false);

    const ready = roomStatusStep(gone.seen, roomStatusKey("CONNECTED", "yarmiplay", 2, 1), 7_000, gone.until);
    expect(ready.show).toBe(true);
  });
});
