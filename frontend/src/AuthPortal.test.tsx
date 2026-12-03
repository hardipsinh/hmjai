// @vitest-environment jsdom
import { act, StrictMode } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import App from "./App";

describe("account access and separate admin console", () => {
  let host: HTMLDivElement;
  let root: Root;
  let user: { id: string; username: string; role: string; guest?: boolean } | null;
  let calls: { url: string; options?: RequestInit }[];
  let activeRequests: number;
  beforeEach(() => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    Element.prototype.scrollIntoView = vi.fn();
    history.replaceState({}, "", "/");
    user = null;
    calls = [];
    activeRequests = 0;
    vi.stubGlobal("fetch", vi.fn(async (url: string, options?: RequestInit) => {
      calls.push({ url, options });
      if (url.endsWith("/auth/csrf")) return Response.json({ token: "csrf", headerName: "X-CSRF-TOKEN" });
      if (url.endsWith("/auth/me")) return user ? Response.json(user) : Response.json({ message: "Sign in required" }, { status: 401 });
      if (url.endsWith("/auth/login") || url.endsWith("/auth/register")) {
        user = { id: "1", username: "alice", role: "USER" };
        return Response.json(user);
      }
      if (url.endsWith("/auth/guest")) {
        user = { id: "guest-id", username: "guest-generated", role: "USER", guest: true };
        return Response.json(user);
      }
      if (url.endsWith("/auth/logout")) { user = null; return new Response(null, { status: 204 }); }
      if (url.endsWith("/status")) return Response.json({ runtime: { available: true }, database: { available: true } });
      if (url.endsWith("/knowledge/sources")) return Response.json([{ id: "source", title: "Approved saved source", url: "https://docs.spring.io/", retrievedAt: "2026-11-04T12:00:00Z" }]);
      if (url.endsWith("/admin/knowledge-policy")) return Response.json({ hosts: ["docs.spring.io"] });
      if (url.includes("/admin/models/catalog")) return Response.json({roots:["D:/models"],directory:"D:/models",parent:null,directories:[],models:[],truncated:false});
      if (url.endsWith("/admin/config")) return Response.json({ settings: { runtimeMode: "SERVER", nativeLibraryDirectory: "", llamaExecutable: "D:/llama/server.exe", chatModelPath: "D:/model.gguf", embeddingModelPath: "", contextSize: 4096, maxTokens: 512, threads: 4, promptThreads: 4, computeBackend: "CPU", gpuLayers: 0, gpuDevice: "", requestTimeoutSeconds: 120 }, runtime: { state: "STOPPED", managed: true, error: null, modelVersion: "model", modelFingerprint: "abc", runtimeMode: "SERVER" } });
      if (url.includes("/admin/calls")) return Response.json({ items: [], nextCursor: null });
      if (url.endsWith("/admin/users")) return Response.json(options?.method === "POST" ? { id: "2", username: "bob", role: "USER" } : []);
      if (url.endsWith("/admin/system")) return Response.json({ application: { name: "HMJ AI", pid: 1, uptimeMs: 6000, javaVersion: "21" }, runtime: { available: true, active: activeRequests, waiting: 0 }, memory: { heapUsedBytes: 1, heapMaxBytes: 2 }, restart: { supported: true, inProgress: false, reason: null } });
      if (url.endsWith("/admin/system/restart")) return Response.json({ status: "RESTARTING" }, { status: 202 });
      return Response.json([]);
    }));
    host = document.createElement("div"); document.body.append(host); root = createRoot(host);
  });
  afterEach(async () => { await act(async () => root.unmount()); host.remove(); vi.unstubAllGlobals(); vi.useRealTimers(); history.replaceState({}, "", "/"); });
  async function render(path = "/") { history.replaceState({}, "", path); await act(async () => root.render(<App />)); }
  async function click(text: string) {
    const button = Array.from(host.querySelectorAll("button")).find((b) => b.textContent?.trim() === text);
    expect(button, text).toBeTruthy(); await act(async () => button!.click());
  }
  async function fill(id: string, value: string) { await act(async () => {
    const field = host.querySelector<HTMLInputElement>(`#${id}`)!;
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!.call(field, value);
    field.dispatchEvent(new Event("input", { bubbles: true }));
  }); }
  async function submit() { await act(async () => host.querySelector(".auth-card form, .account-form")!.dispatchEvent(new Event("submit", { bubbles: true, cancelable: true }))); }
  it("opens guest chat by default, supports explicit sign in, and returns to guest chat on logout", async () => {
    await render(); expect(host.textContent).toContain("Sign in");
    expect(host.querySelector(".composer")).toBeTruthy();
    expect(host.querySelector(".auth-card")).toBeNull();
    const guestIndex = calls.findIndex((call) => call.url.endsWith("/auth/guest"));
    expect(guestIndex).toBeGreaterThan(-1);
    expect(calls.findIndex((call) => call.url.endsWith("/conversations"))).toBeGreaterThan(guestIndex);
    await click("Sign in");
    await fill("username", "alice"); await fill("password", "password-example"); await submit();
    expect(host.querySelector(".composer")).toBeTruthy();
    const login = calls.find((c) => c.url.endsWith("/auth/login"))!;
    expect(new Headers(login.options?.headers).get("X-CSRF-TOKEN")).toBe("csrf");
    expect(host.querySelector('a[href="/admin"]')).toBeNull();
    expect(host.querySelector(".auth-card")).toBeNull();
    await click("Sign out"); expect(host.querySelector(".composer")).toBeTruthy(); expect(host.textContent).toContain("Guest session"); expect(host.textContent).toContain("Sign in");
  });
  it("offers self-registration only on the normal account page", async () => {
    await render(); await click("Sign in"); await click("Create an account"); await fill("username", "alice"); await fill("password", "password-example"); await submit();
    expect(calls.some((c) => c.url.endsWith("/auth/register"))).toBe(true);
  });
  it("keeps /admin separate and rejects normal users", async () => {
    user = { id: "1", username: "alice", role: "USER" }; await render("/admin");
    expect(host.textContent).toContain("Administrator access required"); expect(host.querySelector(".composer")).toBeNull();
    expect(calls.some((c) => c.url.includes("/admin/calls"))).toBe(false);
  });
  it("shows admin login without registration", async () => {
    await render("/admin"); expect(host.textContent).toContain("Admin sign in"); expect(host.textContent).not.toContain("Create an account");
    expect(host.textContent).not.toContain("Continue as guest");
  });
  it("keeps the same guest session when sign in is cancelled and clears entered credentials", async () => {
    await render(); expect(host.textContent).toContain("Guest history");
    expect(host.querySelector(".composer")).toBeTruthy();
    await click("Sign in");
    await fill("username", "alice"); await fill("password", "password-example");
    await click("Return to chat");
    expect(host.querySelector(".auth-card")).toBeNull();
    expect(host.querySelector(".composer")).toBeTruthy();
    expect(host.textContent).toContain("Guest session");
    expect(host.textContent).toContain("Guest history is available only during this session");
    const guestIndex = calls.findIndex((call) => call.url.endsWith("/auth/guest"));
    expect(guestIndex).toBeGreaterThan(0);
    expect(calls[guestIndex - 1].url).toBe("/api/v1/auth/csrf");
    expect(new Headers(calls[guestIndex].options?.headers).get("X-CSRF-TOKEN")).toBe("csrf");
    expect(calls[guestIndex].options?.body).toBeUndefined();
    expect(calls.slice(guestIndex + 1).some((call) => call.url.endsWith("/auth/csrf"))).toBe(true);
    expect(calls.some((call) => /\/auth\/(login|register)$/.test(call.url))).toBe(false);
    expect(host.textContent).not.toContain("Knowledge library");
    expect(calls.some((call) => call.url.endsWith("/knowledge/sources"))).toBe(false);
    await click("Sign in");
    expect(host.querySelector<HTMLInputElement>("#username")!.value).toBe("");
    expect(host.querySelector<HTMLInputElement>("#password")!.value).toBe("");
    expect(calls.filter((call) => call.url.endsWith("/auth/guest"))).toHaveLength(1);
  });
  it("clears private history when the session changes in another tab", async () => {
    user = { id: "1", username: "alice", role: "USER" }; await render();
    expect(host.querySelector(".composer")).toBeTruthy();
    user = null;
    await act(async () => window.dispatchEvent(new Event("focus")));
    expect(host.querySelector(".composer")).toBeTruthy();
    expect(host.textContent).toContain("Guest session");
    expect(host.textContent).toContain("Sign in");
  });
  it.each(["USER", "ADMIN"])("keeps knowledge administration out of the %s chat view", async (role) => {
    user = { id: "knowledge-user", username: "reader", role };
    await render();
    expect(host.textContent).not.toContain("Knowledge library");
    expect(calls.some((call) => call.url.endsWith("/knowledge/sources"))).toBe(false);
  });
  it("allows admins to create user accounts and review restart before submitting", async () => {
    user = { id: "a", username: "operator", role: "ADMIN" }; await render("/admin");
    await act(async () => { await import("./AdminConsole"); });
    expect(host.querySelector(".composer")).toBeNull(); expect(host.textContent).toContain("API calls");
    await click("Users"); await fill("new-username", "bob"); await fill("new-password", "password-example"); await submit();
    expect(calls.some((c) => c.url.endsWith("/admin/users") && c.options?.method === "POST")).toBe(true);
    await click("Management"); await click("Restart Spring server");
    expect(calls.some((c) => c.url.endsWith("/system/restart"))).toBe(false);
    vi.useFakeTimers();
    await click("Confirm restart"); expect(host.textContent).toContain("Restarting");
    expect(calls.some((c) => c.url.endsWith("/system/restart") && c.options?.method === "POST")).toBe(true);
    user = null;
    await act(async () => vi.advanceTimersByTimeAsync(3000));
    expect(host.textContent).toContain("Admin sign in");
    expect(host.textContent).toContain("Your session ended");
  });
  it("prevents restarting while generation is active", async () => {
    activeRequests = 1; user = { id: "a", username: "operator", role: "ADMIN" };
    await render("/admin"); await act(async () => { await import("./AdminConsole"); }); await click("Management");
    const restart = Array.from(host.querySelectorAll("button")).find((node) => node.textContent === "Restart Spring server")!;
    expect(restart.disabled).toBe(true);
    expect(calls.some((c) => c.url.endsWith("/system/restart"))).toBe(false);
  });
  it("shows the Administration menu only for an administrator and renders configuration inline", async () => {
    user = { id: "a", username: "operator", role: "ADMIN" }; await render();
    const administration = host.querySelector<HTMLAnchorElement>('a[href="/admin"]')!;
    expect(administration.textContent).toContain("Administration"); expect(administration.target).toBe("");
    await render("/admin"); await act(async () => { await import("./AdminConsole"); });
    for (const label of ["API Logs", "Configuration", "Users", "Management"]) expect(host.textContent).toContain(label);
    await click("Configuration"); await act(async () => { await import("./Administration"); });
    expect(host.querySelector("#computeBackend")).toBeTruthy();
    expect(host.querySelector("#chatModelPath")).toBeTruthy();
    expect(host.querySelector(".drawer-layer")).toBeNull();
    expect(host.querySelector('[aria-label="Administration views"]')).toBeNull();
    const chat = Array.from(host.querySelectorAll("a")).find((link) => link.textContent?.includes("Open chat"))!;
    expect(chat.getAttribute("href")).toBe("/"); expect(chat.target).toBe("");
    await click("Knowledge Library");
    expect(host.textContent).toContain("Approved saved source");
    expect(host.querySelector("#source-url")).toBeTruthy();
    expect(host.querySelector(".drawer-layer")).toBeNull();
  });
  it("renders the main chat while session initialization is still pending", async () => {
    const previousFetch = globalThis.fetch;
    let resolveSession!: (response: Response) => void;
    vi.stubGlobal("fetch", (url: string, options?: RequestInit) => url.endsWith("/auth/me")
      ? new Promise<Response>((resolve) => { resolveSession = resolve; }) : previousFetch(url, options));
    await render();
    expect(host.querySelector(".composer")).toBeTruthy();
    expect(host.querySelector(".auth-card")).toBeNull();
    expect(host.querySelector<HTMLButtonElement>('[aria-label="Send message"]')!.disabled).toBe(true);
    expect(calls.some((call) => call.url.endsWith("/conversations"))).toBe(false);
    await act(async () => resolveSession(Response.json({ message: "Sign in required" }, { status: 401 })));
    expect(host.textContent).toContain("Guest session");
  });
  it("creates one guest session during React StrictMode initialization", async () => {
    await act(async () => root.render(<StrictMode><App /></StrictMode>));
    expect(host.querySelector(".composer")).toBeTruthy();
    expect(calls.filter((call) => call.url.endsWith("/auth/guest"))).toHaveLength(1);
  });
  it("waits for pending guest authentication before submitting an explicit login", async () => {
    await render(); await click("Sign in");
    await fill("username", "alice"); await fill("password", "password-example");
    const previousFetch = globalThis.fetch;
    let resolveGuest!: (response: Response) => void;
    vi.stubGlobal("fetch", (url: string, options?: RequestInit) => url.endsWith("/auth/guest")
      ? new Promise<Response>((resolve) => { resolveGuest = resolve; }) : previousFetch(url, options));
    user = null;
    await act(async () => window.dispatchEvent(new Event("focus")));
    await submit();
    expect(calls.filter((call) => call.url.endsWith("/auth/login"))).toHaveLength(0);
    await act(async () => resolveGuest(Response.json({ id: "guest-id", username: "guest-generated", role: "USER", guest: true })));
    expect(calls.filter((call) => call.url.endsWith("/auth/login"))).toHaveLength(1);
    expect(host.textContent).toContain("alice");
    expect(host.textContent).not.toContain("Guest session");
  });
  it("does not let an earlier session check replace a successful sign in", async () => {
    await render(); await click("Sign in");
    await fill("username", "alice"); await fill("password", "password-example");
    const previousFetch = globalThis.fetch;
    let resolveOldSession!: (response: Response) => void;
    vi.stubGlobal("fetch", (url: string, options?: RequestInit) => url.endsWith("/auth/me")
      ? new Promise<Response>((resolve) => { resolveOldSession = resolve; }) : previousFetch(url, options));
    await act(async () => window.dispatchEvent(new Event("focus")));
    await submit();
    await act(async () => resolveOldSession(Response.json({ id: "guest-id", username: "guest-generated", role: "USER", guest: true })));
    expect(host.textContent).toContain("alice");
    expect(host.textContent).not.toContain("Guest session");
    expect(host.querySelector(".auth-card")).toBeNull();
  });
  it.each(["login", "register"])("restores ready guest chat after delayed initialization and rejected %s", async (action) => {
    await render(); await click("Sign in");
    if (action === "register") await click("Create an account");
    await fill("username", "alice"); await fill("password", "password-example");
    const previousFetch = globalThis.fetch;
    let resolveGuest!: (response: Response) => void;
    vi.stubGlobal("fetch", (url: string, options?: RequestInit) => {
      if (url.endsWith("/auth/guest")) return new Promise<Response>((resolve) => { resolveGuest = resolve; });
      if (url.endsWith(`/auth/${action}`)) return Promise.resolve(Response.json({ message: "Authentication rejected" }, { status: action === "login" ? 401 : 409 }));
      if (url.endsWith("/conversations")) return Promise.resolve(Response.json([{ id: "guest-conversation", title: "Recovered guest history", createdAt: "2026-11-04T12:00:00Z", updatedAt: "2026-11-04T12:00:00Z" }]));
      return previousFetch(url, options);
    });
    user = null;
    await act(async () => window.dispatchEvent(new Event("focus")));
    await submit();
    await act(async () => {
      user = { id: "guest-id", username: "guest-generated", role: "USER", guest: true };
      resolveGuest(Response.json(user));
    });
    expect(host.querySelector('[role="alert"]')?.textContent).toContain("Authentication rejected");
    await click("Return to chat");
    expect(host.querySelector(".auth-card")).toBeNull();
    expect(host.querySelector('[role="alert"]')).toBeNull();
    await act(async () => {
      const composer = host.querySelector<HTMLTextAreaElement>(".composer textarea")!;
      Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, "value")!.set!.call(composer, "Continue guest conversation");
      composer.dispatchEvent(new Event("input", { bubbles: true }));
    });
    expect(host.querySelector<HTMLButtonElement>('[aria-label="Send message"]')!.disabled).toBe(false);
    expect(host.textContent).toContain("Recovered guest history");
    expect(host.textContent).toContain("Guest session");
  });
});
