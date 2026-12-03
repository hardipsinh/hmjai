// @vitest-environment jsdom
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import MessageView from "./MessageView";
import type { Message } from "./types";

const markdownRender = vi.hoisted(() => vi.fn());
vi.mock("react-markdown", () => ({ default: ({ children }: { children: string }) => { markdownRender(children); return children; } }));

let host: HTMLDivElement, root: Root;
const message: Message = { id: "answer", role: "assistant", content: '{"answer":1}', outputFormat: "JSON", metadata: { learningCaseId: "5cc4a058-af2b-407b-8c0a-ae94e845977f" } };
beforeEach(() => {
  markdownRender.mockClear();
  (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  host = document.createElement("div"); document.body.append(host); root = createRoot(host);
});
afterEach(async () => { await act(async () => root.unmount()); host.remove(); vi.unstubAllGlobals(); });
function button(label: string) { const found = [...host.querySelectorAll('button')].find(node => node.textContent?.trim() === label); if (!found) throw new Error(`Missing button ${label}`); return found; }
it("does not reparse a completed long answer when its parent renders repeatedly", async () => {
  const saved: Message = { id: "saved", role: "assistant", content: "A completed **long answer**.\n".repeat(1000) };
  const onDetails = vi.fn();
  await act(async () => root.render(<MessageView message={saved} streaming={false} onDetails={onDetails} />));
  for (let i = 0; i < 25; i++) {
    await act(async () => root.render(<MessageView message={saved} streaming={false} onDetails={onDetails} />));
  }
  expect(markdownRender).toHaveBeenCalledTimes(1);
  expect(host.querySelector(".message-content")?.textContent).toBe(saved.content);
});
it("validates corrected JSON and queues owner feedback without changing the answer", async () => {
  const requests: unknown[] = [];
  vi.stubGlobal("fetch", vi.fn(async (url: string, options?: RequestInit) => {
    if (url.endsWith("/csrf")) return Response.json({ token: "csrf", headerName: "X-CSRF-TOKEN" });
    requests.push(JSON.parse(options!.body as string)); return Response.json({ id: "review", status: "PENDING" });
  }));
  await act(async () => root.render(<MessageView message={message} streaming={false} onDetails={() => {}} canReview />));
  await act(async () => button("Correct").click());
  const input = host.querySelector<HTMLTextAreaElement>('[aria-label="Corrected response"]')!;
  async function edit(value: string) { await act(async () => { Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, "value")!.set!.call(input, value); input.dispatchEvent(new Event("input", { bubbles: true })); }); }
  await edit("{invalid}");
  await act(async () => button("Submit correction").click());
  expect(requests).toHaveLength(0); expect(host.querySelector('[role="alert"]')?.textContent).toContain("valid JSON");
  await edit('{"answer":2}');
  await act(async () => button("Submit correction").click());
  expect(requests[0]).toMatchObject({ caseId: message.metadata!.learningCaseId, kind: "CORRECT", correctedOutput: { answer: 2 } });
  expect(host.querySelector('code')?.textContent).toBe('{"answer":1}');
  expect(host.textContent).toContain("Pending administrator review");
});
it("hides feedback for guests, incomplete responses, and uncaptured responses", async () => {
  for (const props of [{ message, canReview: false, streaming: false }, { message, canReview: true, streaming: true }, { message: { ...message, interrupted: true }, canReview: true, streaming: false }, { message: { ...message, metadata: {} }, canReview: true, streaming: false }]) {
    await act(async () => root.render(<MessageView {...props} onDetails={() => {}} />));
    expect([...host.querySelectorAll('button')].some(node => node.textContent === 'Accept')).toBe(false);
  }
});
it("shows search outcomes, pending evidence and immutable source provenance without a confidence score", async () => {
  await act(async () => root.render(<MessageView message={{ id: "web", role: "assistant", content: "Answer", metadata: { searchOutcome: "SUCCESS", evidenceStatus: "PENDING_REVIEW", sources: [{ id: "source", url: "https://example.com/page", title: "Public page", revisionId: "revision-1", status: "PENDING", version: 2, retrievedAt: "2026-11-05T12:00:00Z" }] } }} streaming={false} onDetails={() => {}} />));
  expect(host.textContent).toContain("Search outcome: SUCCESS");
  expect(host.textContent).toContain("Evidence status: Source-backed, unreviewed");
  expect(host.textContent).toContain("Review status: PENDING");
  expect(host.textContent).toContain("Revision: revision-1 · version 2");
  expect(host.querySelector('a')?.href).toBe("https://example.com/page");
  expect(host.textContent).not.toContain("%");
});
