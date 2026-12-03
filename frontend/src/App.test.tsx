// @vitest-environment jsdom
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import App from "./App";

const encoder = new TextEncoder();
function event(name: string, value: object) {
  return encoder.encode(`event: ${name}\ndata: ${JSON.stringify(value)}\n\n`);
}
function response(events: Uint8Array[]) {
  return new Response(
    new ReadableStream({
      start(controller) {
        events.forEach((value) => controller.enqueue(value));
        controller.close();
      },
    }),
    { headers: { "content-type": "text/event-stream" } },
  );
}
function result(conversationId: string) {
  return event("result", {
    conversationId,
    requestId: "request",
    outputFormat: "TEXT",
    output: "Completed answer",
    metadata: {},
  });
}
describe("conversation identity across failed and cancelled requests", () => {
  let host: HTMLDivElement;
  let root: Root;
  let fetchMock: ReturnType<typeof vi.fn>;
  const asks: Record<string, unknown>[] = [];
  let ask: () => Response;
  beforeEach(async () => {
    (
      globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }
    ).IS_REACT_ACT_ENVIRONMENT = true;
    Element.prototype.scrollIntoView = vi.fn();
    asks.length = 0;
    ask = () => response([]);
    fetchMock = vi.fn(async (input: string, options?: RequestInit) => {
      if (input === "/api/v1/auth/me") return Response.json({ id: "test", username: "test", role: "USER" });
      if (input === "/api/v1/auth/csrf") return Response.json({ token: "csrf", headerName: "X-CSRF-TOKEN" });
      if (input === "/api/v1/learning/capabilities") return Response.json({ reviewEnabled: true, captureEnabled: true, examplesEnabled: true, exportEnabled: true, trainingEnabled: false, canCapture: true });
      if (input === "/api/v1/web/capabilities") return Response.json({ enabled: true, guestEnabled: true });
      if (input === "/api/v1/ask") {
        asks.push(JSON.parse(options!.body as string));
        return ask();
      }
      if (input === "/api/v1/status")
        return Response.json({
          runtime: { available: true },
          database: { available: true },
        });
      if (input === "/api/v1/conversations") return Response.json([]);
      return Response.json({ cancelled: true });
    });
    vi.stubGlobal("fetch", fetchMock);
    host = document.createElement("div");
    document.body.appendChild(host);
    root = createRoot(host);
    await act(async () => {
      root.render(<App />);
    });
  });
  afterEach(async () => {
    await act(async () => root.unmount());
    host.remove();
    vi.unstubAllGlobals();
  });
  function button(label: string) {
    const match = Array.from(host.querySelectorAll("button")).find(
      (node) =>
        node.getAttribute("aria-label") === label ||
        node.textContent?.trim() === label,
    );
    if (!match) throw new Error(`Missing button: ${label}`);
    return match;
  }
  async function send() {
    await act(async () => {
      // The text setter must use the native setter so React observes the input event.
      const input = host.querySelector<HTMLTextAreaElement>(".prompt-input")!;
      const setter = Object.getOwnPropertyDescriptor(
        HTMLTextAreaElement.prototype,
        "value",
      )!.set!;
      setter.call(input, "Help me retry this request");
      input.dispatchEvent(new Event("input", { bubbles: true }));
    });
    await act(async () => {
      host
        .querySelector("form.composer")!
        .dispatchEvent(
          new Event("submit", { bubbles: true, cancelable: true }),
        );
    });
  }
  async function waitIdle() {
    await vi.waitFor(() =>
      expect(host.querySelector('[aria-label="Stop response"]')).toBeNull(),
    );
  }
  it("sends edited search terms only in Online mode, keeping other modes unchanged", async () => {
    ask = () => response([result("existing")]);
    const select = host.querySelector<HTMLSelectElement>('[aria-label="Connection mode"]')!;
    await act(async () => { select.value = "ONLINE"; select.dispatchEvent(new Event("change", { bubbles: true })); });
    const query = host.querySelector<HTMLInputElement>('#web-search-query')!;
    expect(query.maxLength).toBe(512);
    expect(host.textContent).toContain("Conversation history is never sent");
    await act(async () => { Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!.call(query, "public release date"); query.dispatchEvent(new Event("input", { bubbles: true })); });
    await send(); await waitIdle();
    expect(asks[0]).toMatchObject({ mode: "ONLINE", searchQuery: "public release date" });
    await act(async () => { select.value = "OFFLINE"; select.dispatchEvent(new Event("change", { bubbles: true })); });
    await send(); await waitIdle();
    expect(asks[1].mode).toBe("OFFLINE"); expect(asks[1].searchQuery).toBeUndefined();
  });
  it("permits guests to search when enabled and blocks when capability is unavailable", async () => {
    const originalFetch = fetchMock.getMockImplementation()!;
    let enabled = true;
    fetchMock.mockImplementation(async (input: string, options?: RequestInit) => input === "/api/v1/auth/me"
      ? Response.json({ id: "guest-web", username: "Guest", role: "USER", guest: true })
      : input === "/api/v1/web/capabilities" ? Response.json({ enabled, guestEnabled: true }) : originalFetch(input, options));
    await act(async () => root.render(<App key="guest-web" />));
    let select = host.querySelector<HTMLSelectElement>('[aria-label="Connection mode"]')!;
    await act(async () => { select.value = "ONLINE"; select.dispatchEvent(new Event("change", { bubbles: true })); });
    ask = () => response([result("guest-web")]); await send(); await waitIdle();
    expect(asks[0].mode).toBe("ONLINE");
    enabled = false;
    await act(async () => root.render(<App key="web-disabled" />));
    select = host.querySelector<HTMLSelectElement>('[aria-label="Connection mode"]')!;
    await act(async () => { select.value = "ONLINE"; select.dispatchEvent(new Event("change", { bubbles: true })); });
    await send();
    expect(asks).toHaveLength(1);
    expect(host.textContent).toContain("An administrator can enable it in Web Sources");
  });
  it("keeps capture and approved examples opt-in for each request", async () => {
    ask = () => response([result("existing")]);
    await send();
    await waitIdle();
    expect(asks[0]).toMatchObject({ recordForLearning: false, useExamples: false });
    const capture = host.querySelector<HTMLInputElement>('#record-for-learning');
    const examples = host.querySelector<HTMLInputElement>('#use-learning-examples');
    expect(capture?.checked).toBe(false);
    expect(examples?.checked).toBe(false);
    await act(async () => { capture!.click(); examples!.click(); });
    await send();
    await waitIdle();
    expect(asks[1]).toMatchObject({ recordForLearning: true, useExamples: true });
  });
  it("never offers capture or owner feedback to a guest even when capabilities allow capture", async () => {
    const originalFetch = fetchMock.getMockImplementation()!;
    fetchMock.mockImplementation(async (input: string, options?: RequestInit) => input === "/api/v1/auth/me"
      ? Response.json({ id: "guest", username: "Guest", role: "USER", guest: true })
      : originalFetch(input, options));
    await act(async () => root.render(<App key="guest" />));
    expect(host.querySelector('#record-for-learning')).toBeNull();
    ask = () => response([event("result", { conversationId: "guest-chat", outputFormat: "TEXT", output: "Guest answer", metadata: { learningCaseId: "case" } })]);
    await send(); await waitIdle();
    expect(asks[0].recordForLearning).toBe(false);
    expect([...host.querySelectorAll('button')].some(node => node.textContent === "Accept")).toBe(false);
  });
  it("keeps chat usable with learning off when the learning endpoint is absent", async () => {
    const originalFetch = fetchMock.getMockImplementation()!;
    fetchMock.mockImplementation(async (input: string, options?: RequestInit) => input === "/api/v1/learning/capabilities"
      ? Response.json({ message: "Not found" }, { status: 404 })
      : originalFetch(input, options));
    await act(async () => root.render(<App key="older-service" />));
    expect(host.querySelector('#record-for-learning')).toBeNull();
    ask = () => response([result("existing")]); await send(); await waitIdle();
    expect(asks[0]).toMatchObject({ recordForLearning: false, useExamples: false });
    expect(host.textContent).toContain("Completed answer");
  });
  it.each(["MODEL_UNAVAILABLE", "SCHEMA_VALIDATION_FAILED"])(
    "does not reuse an unpersisted meta conversation after %s",
    async (code) => {
      ask = () =>
        response([
          event("meta", { requestId: "first", conversationId: "unpersisted" }),
          event("error", { code, message: "Could not complete" }),
        ]);
      await send();
      await waitIdle();
      ask = () => response([result("persisted")]);
      await send();
      await waitIdle();
      expect(asks).toHaveLength(2);
      expect(asks[1].conversationId).toBeUndefined();
    },
  );
  it("does not reuse an unpersisted meta conversation after Stop", async () => {
    let controller!: ReadableStreamDefaultController<Uint8Array>;
    ask = () =>
      new Response(
        new ReadableStream({
          start(value) {
            controller = value;
            controller.enqueue(
              event("meta", {
                requestId: "first",
                conversationId: "unpersisted",
              }),
            );
          },
        }),
        { headers: { "content-type": "text/event-stream" } },
      );
    await send();
    await act(async () => {
      button("Stop response").click();
    });
    controller.close();
    ask = () => response([result("persisted")]);
    await send();
    await waitIdle();
    expect(asks[1].conversationId).toBeUndefined();
    expect(
      fetchMock.mock.calls.some(
        ([url, options]) =>
          url === "/api/v1/requests/first" && options?.method === "DELETE",
      ),
    ).toBe(true);
  });
  it("keeps every received token when Stop is pressed before a rendering frame", async () => {
    vi.stubGlobal("requestAnimationFrame", vi.fn(() => 42));
    vi.stubGlobal("cancelAnimationFrame", vi.fn());
    let controller!: ReadableStreamDefaultController<Uint8Array>;
    ask = () => new Response(new ReadableStream({ start(value) { controller = value; } }),
      { headers: { "content-type": "text/event-stream" } });
    await send();
    await act(async () => {
      controller.enqueue(event("meta", { requestId: "batch-stop" }));
      controller.enqueue(event("token", { text: "Hello" }));
      controller.enqueue(event("token", { text: " 世界 😀" }));
    });
    await act(async () => button("Stop response").click());
    expect(host.querySelector(".assistant-message .message-content")?.textContent).toBe("Hello 世界 😀");
    expect(host.textContent).toContain("Response stopped");
    await act(async () => controller.close());
  });
  it("preserves an existing conversation identity after a failed turn", async () => {
    ask = () => response([result("existing")]);
    await send();
    await waitIdle();
    ask = () =>
      response([
        event("meta", { requestId: "failed", conversationId: "transient" }),
        event("error", { message: "Model unavailable" }),
      ]);
    await send();
    await waitIdle();
    ask = () => response([result("existing")]);
    await send();
    await waitIdle();
    expect(asks[2].conversationId).toBe("existing");
  });
  it("does not let an old result replace the newer persisted active conversation", async () => {
    let controller!: ReadableStreamDefaultController<Uint8Array>;
    ask = () =>
      new Response(
        new ReadableStream({
          start(value) {
            controller = value;
            controller.enqueue(
              event("meta", {
                requestId: "old",
                conversationId: "unpersisted-old",
              }),
            );
          },
        }),
        { headers: { "content-type": "text/event-stream" } },
      );
    await send();
    await act(async () => {
      button("New conversation").click();
    });
    ask = () => response([result("persisted-new")]);
    await send();
    await waitIdle();
    await act(async () => {
      controller.enqueue(result("unpersisted-old"));
      controller.close();
    });
    await send();
    await waitIdle();
    expect(asks[2].conversationId).toBe("persisted-new");
  });
});
