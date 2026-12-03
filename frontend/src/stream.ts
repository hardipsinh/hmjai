/** Reads standard SSE, preserving UTF-8 characters across network chunks. */
export async function consumeEvents(
  body: ReadableStream<Uint8Array>,
  onEvent: (event: string, data: unknown) => void,
) {
  const reader = body.getReader();
  const decoder = new TextDecoder();
  let buffer = "",
    event = "message",
    data: string[] = [];
  const line = (value: string) => {
    if (!value) {
      if (data.length) {
        let parsed: unknown;
        try {
          parsed = JSON.parse(data.join("\n"));
        } catch {
          throw new Error("Invalid event data received from the server.");
        }
        onEvent(event, parsed);
      }
      event = "message";
      data = [];
      return;
    }
    if (value.startsWith(":")) return;
    const split = value.indexOf(":");
    const key = split === -1 ? value : value.slice(0, split);
    let content = split === -1 ? "" : value.slice(split + 1);
    if (content.startsWith(" ")) content = content.slice(1);
    if (key === "event") event = content;
    if (key === "data") data.push(content);
  };
  const drain = (finished: boolean) => {
    let pos = 0;
    for (let i = 0; i < buffer.length; i++) {
      if (buffer[i] !== "\n" && buffer[i] !== "\r") continue;
      if (buffer[i] === "\r" && i === buffer.length - 1 && !finished) break;
      line(buffer.slice(pos, i));
      if (buffer[i] === "\r" && buffer[i + 1] === "\n") i++;
      pos = i + 1;
    }
    buffer = buffer.slice(pos);
    if (finished && buffer) {
      line(buffer);
      buffer = "";
    }
    if (finished && data.length) line("");
  };
  try {
    while (true) {
      const { done, value } = await reader.read();
      buffer += decoder.decode(value, { stream: !done });
      drain(done);
      if (done) break;
    }
  } catch (error) {
    await reader.cancel().catch(() => {});
    throw error;
  } finally {
    reader.releaseLock();
  }
}

/** Both navigation and cancellation invalidate callbacks from older streams. */
export class RunGuard {
  private sequence = 0;
  start() {
    return ++this.sequence;
  }
  invalidate() {
    this.sequence++;
  }
  isCurrent(run: number) {
    return run === this.sequence;
  }
}

type ScheduleFrame = (callback: () => void) => () => void;

function scheduleFrame(callback: () => void): () => void {
  let done = false;
  const finish = () => {
    if (done) return;
    done = true;
    if (frame !== undefined) cancelAnimationFrame(frame);
    clearTimeout(timeout);
    callback();
  };
  const frame = typeof requestAnimationFrame === "function" ? requestAnimationFrame(finish) : undefined;
  // Hidden tabs may pause animation frames; retain bounded progress there too.
  const timeout = setTimeout(finish, frame === undefined ? 16 : 100);
  return () => {
    done = true;
    if (frame !== undefined) cancelAnimationFrame(frame);
    clearTimeout(timeout);
  };
}

/** First token is immediate; subsequent bursts share a render without pacing or truncation. */
export class TokenBatcher {
  private first = true;
  private closed = false;
  private pending: string[] = [];
  private cancelFrame?: () => void;

  constructor(private readonly emit: (text: string) => void, private readonly schedule: ScheduleFrame = scheduleFrame) {}

  push(text: string) {
    if (this.closed || !text) return;
    if (this.first) { this.first = false; this.emit(text); return; }
    this.pending.push(text);
    this.cancelFrame ??= this.schedule(() => {
      this.cancelFrame = undefined;
      this.flush();
    });
  }

  flush() {
    this.cancelFrame?.();
    this.cancelFrame = undefined;
    const text = this.pending.join("");
    this.pending = [];
    if (!this.closed && text) this.emit(text);
  }

  dispose() {
    this.closed = true;
    this.cancelFrame?.();
    this.cancelFrame = undefined;
    this.pending = [];
  }
}
