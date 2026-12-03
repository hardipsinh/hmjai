// @vitest-environment jsdom
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import RequestLog from "./RequestLog";

const call = { id: "call-1", startedAt: "2026-11-04T14:00:00Z", method: "POST",
  path: "/v1/responses", httpStatus: 400, outcome: "FAILED", durationMs: 14 };
const detail = { call, requestBody: '{"input":"Original question"}', responseBody: '{"code":"INVALID_INPUT"}',
  requestTruncated: false, responseTruncated: true, responseType: "application/json" };
describe("Request log", () => {
  let host: HTMLDivElement, root: Root, fetchMock: ReturnType<typeof vi.fn>;
  beforeEach(async () => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    fetchMock = vi.fn(async (url: string) => Response.json(url.includes("/calls/")
      ? detail : { items: [call], nextCursor: null }));
    vi.stubGlobal("fetch", fetchMock);
    host = document.createElement("div"); document.body.appendChild(host);
    root = createRoot(host);
    await act(async () => root.render(<RequestLog />));
  });
  afterEach(async () => { await act(async () => root.unmount()); host.remove(); vi.unstubAllGlobals(); });
  it("shows failed calls and opens the recorded request and response", async () => {
    expect(host.textContent).toContain("HTTP 400");
    await act(async () => host.querySelector<HTMLButtonElement>(".call-row")!.click());
    expect(host.querySelector('pre[aria-label="Request body"]')?.textContent).toContain("Original question");
    expect(host.querySelector('pre[aria-label="Response body"]')?.textContent).toContain("INVALID_INPUT");
    expect(host.textContent).toContain("(truncated)");
  });
  it("filters calls and reports an empty result", async () => {
    await act(async () => {
      const input = host.querySelector<HTMLInputElement>("#call-path")!;
      Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!.call(input, "/api/v1/ask");
      input.dispatchEvent(new Event("input", { bubbles: true }));
    });
    fetchMock.mockImplementation(async () => Response.json({ items: [], nextCursor: null }));
    await act(async () => host.querySelector("form")!.dispatchEvent(new Event("submit", { bubbles: true, cancelable: true })));
    expect(fetchMock.mock.calls.at(-1)?.[0]).toContain("path=%2Fapi%2Fv1%2Fask");
    expect(host.textContent).toContain("No matching API calls");
    expect(host.querySelector(".call-row")).toBeNull();
  });
  it("reports detail errors and permits retry", async () => {
    fetchMock.mockImplementation(async () => Response.json({ message: "API call not found" }, { status: 404 }));
    await act(async () => host.querySelector<HTMLButtonElement>(".call-row")!.click());
    expect(host.querySelector('[role="alert"]')?.textContent).toContain("API call not found");
    fetchMock.mockImplementation(async () => Response.json(detail));
    await act(async () => Array.from(host.querySelectorAll("button")).find(b => b.textContent === "Retry call details")!.click());
    expect(host.querySelector('pre[aria-label="Response body"]')?.textContent).toContain("INVALID_INPUT");
  });
});
