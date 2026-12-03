import { describe, expect, it, vi } from "vitest";
import { consumeEvents, RunGuard, TokenBatcher } from "./stream";

describe("stream rendering batches", () => {
  function fixture() {
    let frame: (() => void) | undefined;
    const emit = vi.fn();
    const cancel = vi.fn();
    const batcher = new TokenBatcher(emit, callback => { frame = callback; return cancel; });
    return { emit, cancel, batcher, frame: () => frame!() };
  }
  it("shows the first token immediately and renders a burst in one frame without losing characters", () => {
    const { emit, batcher, frame } = fixture();
    batcher.push("First ");
    expect(emit.mock.calls).toEqual([["First "]]);
    for (let i = 0; i < 1000; i++) batcher.push("café 世界 😀\n");
    expect(emit).toHaveBeenCalledTimes(1);
    frame();
    expect(emit).toHaveBeenCalledTimes(2);
    expect(emit.mock.calls[1][0]).toBe("café 世界 😀\n".repeat(1000));
  });
  it("flushes received text before Stop or an error and prevents stale callbacks after disposal", () => {
    const { emit, cancel, batcher, frame } = fixture();
    batcher.push("first"); batcher.push(" tail");
    batcher.flush();
    expect(emit.mock.calls).toEqual([["first"], [" tail"]]);
    expect(cancel).toHaveBeenCalledTimes(1);
    batcher.push(" stale"); batcher.dispose(); frame(); batcher.push(" ignored");
    expect(emit).toHaveBeenCalledTimes(2);
  });
  it("discards pending tokens when the authoritative complete result replaces the stream", () => {
    const { emit, batcher, frame } = fixture();
    batcher.push("partial"); batcher.push(" delayed"); batcher.dispose(); frame();
    expect(emit.mock.calls).toEqual([["partial"]]);
  });
  it("keeps background tabs progressing when animation frames are suspended", () => {
    vi.useFakeTimers();
    vi.stubGlobal("requestAnimationFrame", vi.fn(() => 42));
    vi.stubGlobal("cancelAnimationFrame", vi.fn());
    try {
      const emit = vi.fn();
      const batcher = new TokenBatcher(emit);
      batcher.push("first"); batcher.push(" background tail");
      vi.advanceTimersByTime(100);
      expect(emit.mock.calls).toEqual([["first"], [" background tail"]]);
      batcher.dispose();
      expect(vi.getTimerCount()).toBe(0);
    } finally { vi.useRealTimers(); vi.unstubAllGlobals(); }
  });
  it("cancels the fallback timer after a visible frame so content is emitted only once", () => {
    vi.useFakeTimers();
    let callback!: FrameRequestCallback;
    vi.stubGlobal("requestAnimationFrame", vi.fn(value => { callback = value; return 42; }));
    vi.stubGlobal("cancelAnimationFrame", vi.fn());
    try {
      const emit = vi.fn();
      const batcher = new TokenBatcher(emit);
      batcher.push("first"); batcher.push(" tail"); callback(16);
      vi.advanceTimersByTime(100);
      expect(emit.mock.calls).toEqual([["first"], [" tail"]]);
      expect(vi.getTimerCount()).toBe(0);
      batcher.dispose();
    } finally { vi.useRealTimers(); vi.unstubAllGlobals(); }
  });
});

function stream(parts: Uint8Array[]) {
  return new ReadableStream<Uint8Array>({
    start(c) {
      parts.forEach((p) => c.enqueue(p));
      c.close();
    },
  });
}
describe("SSE transport", () => {
  it("decodes fragmented UTF-8 and CRLF frames", async () => {
    const bytes = new TextEncoder().encode(
      'event: token\r\ndata: {"text":"café 😀"}\r\n\r\n',
    );
    const events: unknown[] = [];
    await consumeEvents(
      stream(Array.from(bytes, (b) => new Uint8Array([b]))),
      (e, d) => events.push([e, d]),
    );
    expect(events).toEqual([["token", { text: "café 😀" }]]);
  });
  it("combines multiple data lines and ignores comments", async () => {
    const events: unknown[] = [];
    await consumeEvents(
      stream([
        new TextEncoder().encode(
          ': ping\nevent: result\ndata: {"output":\ndata: "hello"}\n\n',
        ),
      ]),
      (e, d) => events.push([e, d]),
    );
    expect(events).toEqual([["result", { output: "hello" }]]);
  });
  it("rejects malformed JSON and propagates stream failures", async () => {
    await expect(
      consumeEvents(
        stream([new TextEncoder().encode("data: bad\n\n")]),
        () => {},
      ),
    ).rejects.toThrow("Invalid event data");
    await expect(
      consumeEvents(
        new ReadableStream({
          start(c) {
            c.error(new Error("Disconnected"));
          },
        }),
        () => {},
      ),
    ).rejects.toThrow("Disconnected");
  });
  it("cancels readers on handler error", async () => {
    let cancelled = false;
    const body = new ReadableStream<Uint8Array>({
      start(c) {
        c.enqueue(new TextEncoder().encode("data: {}\n\n"));
      },
      cancel() {
        cancelled = true;
      },
    });
    await expect(
      consumeEvents(body, () => {
        throw new Error("stop");
      }),
    ).rejects.toThrow("stop");
    expect(cancelled).toBe(true);
  });
  it("preserves server error messages and stops processing later events", async () => {
    const seen: string[] = [];
    await expect(
      consumeEvents(
        stream([
          new TextEncoder().encode(
            'event: error\ndata: {"code":"CONTEXT_LIMIT","message":"Start a new conversation"}\n\nevent: token\ndata: {"text":"unexpected"}\n\n',
          ),
        ]),
        (event, data) => {
          if (event === "error")
            throw new Error((data as { message: string }).message);
          seen.push(event);
        },
      ),
    ).rejects.toThrow("Start a new conversation");
    expect(seen).toEqual([]);
  });
});
describe("request lifecycle", () => {
  it("invalidates a cancelled request before a new run and rejects stale writes", () => {
    const guard = new RunGuard();
    const old = guard.start();
    guard.invalidate();
    expect(guard.isCurrent(old)).toBe(false);
    const next = guard.start();
    expect(guard.isCurrent(next)).toBe(true);
    expect(guard.isCurrent(old)).toBe(false);
  });
  it("ignores late tokens from a cancelled stream after a new conversation starts", async () => {
    const guard = new RunGuard();
    const old = guard.start();
    let controller!: ReadableStreamDefaultController<Uint8Array>;
    const body = new ReadableStream<Uint8Array>({
      start(value) {
        controller = value;
      },
    });
    const seen: string[] = [];
    const pending = consumeEvents(body, (_event, data) => {
      if (guard.isCurrent(old)) seen.push((data as { text: string }).text);
    });
    guard.invalidate();
    const current = guard.start();
    controller.enqueue(
      new TextEncoder().encode('event: token\ndata: {"text":"stale"}\n\n'),
    );
    controller.close();
    await pending;
    expect(guard.isCurrent(current)).toBe(true);
    expect(seen).toEqual([]);
  });
});
