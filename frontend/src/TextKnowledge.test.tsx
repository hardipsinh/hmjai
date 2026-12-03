// @vitest-environment jsdom
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { KnowledgeDrawer } from "./Drawers";

let host: HTMLDivElement, root: Root;
const requests: { url: string; options?: RequestInit }[] = [];
beforeEach(() => {
  (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  requests.length = 0;
  vi.stubGlobal("fetch", async (url: string, options?: RequestInit) => {
    requests.push({ url, options });
    if (url.endsWith("/auth/csrf")) return Response.json({ token: "test", headerName: "X-CSRF-TOKEN" });
    if (url.endsWith("/knowledge/text/local") && options?.method === "PUT") return Response.json({ jobId: "text-job" }, { status: 202 });
    if (url.endsWith("/knowledge/text/local")) return Response.json({ id: "local", title: "Leave policy", text: "Annual leave is 18 days.", version: 3 });
    if (url.endsWith("/knowledge/text")) return Response.json({ jobId: "text-job" }, { status: 202 });
    if (url.endsWith("/jobs/text-job")) return Response.json({ status: "COMPLETE" });
    return Response.json([{ id: "local", url: "urn:hmjai:text:local", title: "Leave policy", retrievedAt: "2026-11-05T12:00:00Z" }]);
  });
  host = document.createElement("div"); document.body.append(host); root = createRoot(host);
});
afterEach(async () => { await act(async () => root.unmount()); host.remove(); vi.unstubAllGlobals(); });

it("saves pasted text with its title and displays local sources without external links", async () => {
  await act(async () => root.render(<KnowledgeDrawer inline canManageKnowledge close={() => {}} />));
  const title = host.querySelector<HTMLInputElement>("#source-title");
  const text = host.querySelector<HTMLTextAreaElement>("#source-text");
  expect(title).not.toBeNull(); expect(text).not.toBeNull();
  await act(async () => {
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!.call(title, "Leave policy");
    title!.dispatchEvent(new Event("input", { bubbles: true }));
    Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, "value")!.set!.call(text, "Annual leave is 18 days.\nApproved policy.");
    text!.dispatchEvent(new Event("input", { bubbles: true }));
  });
  await act(async () => text!.closest("form")!.dispatchEvent(new Event("submit", { bubbles: true, cancelable: true })));
  const saved = requests.find((r) => r.url.endsWith("/knowledge/text"));
  expect(JSON.parse(saved!.options!.body as string)).toEqual({ title: "Leave policy", text: "Annual leave is 18 days.\nApproved policy." });
  expect(host.textContent).toContain("complete");
  expect(host.querySelector(".knowledge-list a")).toBeNull();
  expect(host.textContent).toContain("Local text");
});

it("does not show text ingestion controls to a reader", async () => {
  await act(async () => root.render(<KnowledgeDrawer inline canManageKnowledge={false} close={() => {}} />));
  expect(host.querySelector("#source-text")).toBeNull();
  expect(host.querySelector("button[aria-label='Edit Leave policy']")).toBeNull();
});

it("loads existing text for editing and saves to the same entry with its revision", async () => {
  await act(async () => root.render(<KnowledgeDrawer inline canManageKnowledge close={() => {}} />));
  const edit = host.querySelector<HTMLButtonElement>("button[aria-label='Edit Leave policy']");
  expect(edit).not.toBeNull();
  await act(async () => edit!.click());
  const text = host.querySelector<HTMLTextAreaElement>("#source-text")!;
  expect(text.value).toBe("Annual leave is 18 days.");
  expect(host.textContent).toContain("Edit text");
  await act(async () => {
    Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, "value")!.set!.call(text, "Annual leave is 21 days.");
    text.dispatchEvent(new Event("input", { bubbles: true }));
  });
  await act(async () => text.closest("form")!.dispatchEvent(new Event("submit", { bubbles: true, cancelable: true })));
  const saved = requests.find(r => r.url.endsWith("/knowledge/text/local") && r.options?.method === "PUT");
  expect(JSON.parse(saved!.options!.body as string)).toEqual({ title: "Leave policy", text: "Annual leave is 21 days.", version: 3 });
  expect(requests.some(r => r.url.endsWith("/knowledge/text") && r.options?.method === "POST")).toBe(false);
  expect(host.textContent).toContain("complete");
});

it("keeps unsaved edits visible when a newer revision conflicts", async () => {
  await act(async () => root.render(<KnowledgeDrawer inline canManageKnowledge close={() => {}} />));
  const edit = host.querySelector<HTMLButtonElement>("button[aria-label='Edit Leave policy']");
  expect(edit).not.toBeNull();
  await act(async () => edit!.click());
  const originalFetch = globalThis.fetch;
  vi.stubGlobal("fetch", async (url: string, options?: RequestInit) => options?.method === "PUT"
    ? Response.json({ message: "This text changed. Reload before saving." }, { status: 409 })
    : originalFetch(url, options));
  const text = host.querySelector<HTMLTextAreaElement>("#source-text")!;
  await act(async () => text.closest("form")!.dispatchEvent(new Event("submit", { bubbles: true, cancelable: true })));
  expect(host.querySelector("[role=alert]")?.textContent).toContain("Reload before saving");
  expect(text.value).toBe("Annual leave is 18 days.");
});
