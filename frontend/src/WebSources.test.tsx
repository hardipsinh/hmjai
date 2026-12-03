// @vitest-environment jsdom
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import WebSources, { type WebRevision } from "./WebSources";

let host: HTMLDivElement, root: Root;
let requests: { url: string; body: Record<string, unknown> }[];
const revisions: WebRevision[] = [
  { revisionId: "pending-one", sourceId: "source-one", url: "https://example.com/one", title: "First public page", retrievedAt: "2026-11-05T12:00:00Z", contentHash: "hash-one", status: "PENDING", version: 3 },
  { revisionId: "pending-two", sourceId: "source-two", url: "https://example.com/two", title: "Second public page", retrievedAt: "2026-11-05T12:00:00Z", contentHash: "hash-two", status: "PENDING", version: 5 },
  { revisionId: "approved", sourceId: "source-three", url: "https://example.com/three", title: "Published page", retrievedAt: "2026-11-05T12:00:00Z", contentHash: "hash-three", status: "APPROVED", version: 2 },
];
const config = { enabled: false, guestEnabled: true, providerOrder: ["DUCKDUCKGO", "BING"], blockedDomains: [], maxConcurrent: 2, guestLimit: 10, guestWindowSeconds: 600, userLimit: 20, userWindowSeconds: 60 };
beforeEach(async () => {
  (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  requests = [];
  vi.stubGlobal("fetch", vi.fn(async (url: string, options?: RequestInit) => {
    if (url.endsWith("/csrf")) return Response.json({ token: "csrf", headerName: "X-CSRF-TOKEN" });
    if (options?.body) requests.push({ url, body: JSON.parse(options.body as string) });
    if (url.endsWith("/web/config")) return Response.json(config);
    if (url.endsWith("/web/sources")) return Response.json(revisions);
    if (url.endsWith("/sources/pending-one")) return Response.json({ ...revisions[0], text: "Untrusted text <script>alert(1)</script>" });
    if (url.endsWith("/sources/bulk")) return Response.json({ items: [{ revisionId: "pending-one", outcome: "APPLIED", status: "APPROVED", version: 4 }, { revisionId: "pending-two", outcome: "CONFLICT", status: "REJECTED", version: 6, message: "Changed by another administrator" }] });
    return Response.json({});
  }));
  host = document.createElement("div"); document.body.append(host); root = createRoot(host);
  await act(async () => root.render(<WebSources />));
});
afterEach(async () => { await act(async () => root.unmount()); host.remove(); vi.unstubAllGlobals(); });
function button(label: string) { const found = [...host.querySelectorAll('button')].find((node) => node.textContent?.trim() === label); if (!found) throw new Error(`Missing button ${label}`); return found; }
it("requires exact revision confirmation and preserves per-item bulk conflicts", async () => {
  expect(button("Approve selected").disabled).toBe(true);
  await act(async () => { host.querySelector<HTMLInputElement>('[aria-label="Select revision pending-one"]')!.click(); host.querySelector<HTMLInputElement>('[aria-label="Select revision pending-two"]')!.click(); });
  await act(async () => button("Approve selected").click());
  expect(requests).toHaveLength(0);
  expect(host.textContent).toContain("Publish these exact page revisions");
  await act(async () => button("Confirm approve").click());
  expect(requests[0]).toEqual({ url: "/api/v1/admin/web/sources/bulk", body: { action: "APPROVE", items: [{ revisionId: "pending-one", expectedVersion: 3 }, { revisionId: "pending-two", expectedVersion: 5 }] } });
  expect(host.textContent).toContain("APPLIED"); expect(host.textContent).toContain("CONFLICT"); expect(host.textContent).toContain("Changed by another administrator");
});
it("previews source text safely and restricts approval and revocation by status", async () => {
  await act(async () => button("Preview page").click());
  expect(host.textContent).toContain("hash-one"); expect(host.textContent).toContain("Untrusted text <script>alert(1)</script>"); expect(host.querySelector('script')).toBeNull();
  const filter = host.querySelector<HTMLSelectElement>('[aria-label="Filter web revisions"]')!;
  await act(async () => { filter.value = "APPROVED"; filter.dispatchEvent(new Event("change", { bubbles: true })); });
  await act(async () => host.querySelector<HTMLInputElement>('[aria-label="Select revision approved"]')!.click());
  expect(button("Approve selected").disabled).toBe(true); expect(button("Reject selected").disabled).toBe(true); expect(button("Revoke selected").disabled).toBe(false);
});
it("saves the explicit settings object and keeps web search disabled by default", async () => {
  expect((host.querySelector('.web-settings input[type="checkbox"]') as HTMLInputElement).checked).toBe(false);
  await act(async () => host.querySelector('form')!.dispatchEvent(new Event("submit", { bubbles: true, cancelable: true })));
  expect(requests[0]).toEqual({ url: "/api/v1/admin/web/config", body: config });
  expect(host.textContent).toContain("Web search settings saved");
});
