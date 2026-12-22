/** The same error is sent at most once in this many milliseconds. */
export const REPEAT_WINDOW_MS = 5_000;

/** Different errors are capped too: a broken page can throw a new message on every frame. */
export const MAX_EVENTS_PER_MINUTE = 30;

const MINUTE_MS = 60_000;

/**
 * Decides whether an event may be sent. An error inside a render loop can fire
 * hundreds of times a second, and each one would otherwise be a network request
 * from the visitor's browser.
 *
 * Times are passed in as milliseconds from a clock that never goes backwards.
 */
export class Throttle {
  private readonly lastSent = new Map<string, number>();
  private minuteStart = -Infinity;
  private sentThisMinute = 0;
  private pausedUntil = -Infinity;

  /** `key` identifies the error. Returning true counts as sending it. */
  allow(key: string, now: number): boolean {
    if (now < this.pausedUntil) {
      return false;
    }
    // Forgetting old entries first also keeps the map small.
    for (const [other, sentAt] of this.lastSent) {
      if (now - sentAt >= REPEAT_WINDOW_MS) {
        this.lastSent.delete(other);
      }
    }
    if (this.lastSent.has(key)) {
      return false;
    }
    if (now - this.minuteStart >= MINUTE_MS) {
      this.minuteStart = now;
      this.sentThisMinute = 0;
    }
    if (this.sentThisMinute >= MAX_EVENTS_PER_MINUTE) {
      return false;
    }
    this.sentThisMinute++;
    this.lastSent.set(key, now);
    return true;
  }

  /** The server asked us to stop for a while. */
  pause(milliseconds: number, now: number): void {
    this.pausedUntil = Math.max(this.pausedUntil, now + milliseconds);
  }
}
