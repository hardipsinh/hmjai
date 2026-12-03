// @vitest-environment jsdom
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import Administration from "./Administration";

const initial = {
  settings: {
    runtimeMode: "SERVER",
    nativeLibraryDirectory: "",
    llamaExecutable: "D:\\llama\\llama-server.exe",
    chatModelPath: "D:\\models\\qwen.gguf",
    embeddingModelPath: "",
    contextSize: 4096,
    maxTokens: 512,
    threads: 4,
    promptThreads: 4,
    computeBackend: "CPU",
    gpuLayers: 0,
    gpuDevice: "",
    requestTimeoutSeconds: 120,
  },
  runtime: {
    runtimeMode: "SERVER",
    state: "STOPPED",
    managed: true,
    error: null,
    modelVersion: "Qwen3-4B",
    modelFingerprint: "abc123",
  },
};
describe("Administration configuration", () => {
  it("keeps full-page model selection as a draft until save and explicit activation", async () => {
    const candidate = "D:\\models\\Qwen3-8B.gguf";
    fetchMock.mockImplementation(async (url: string, options?: RequestInit) => {
      if (url.includes("/models/catalog")) return Response.json({ roots: ["D:\\models"], directory: "D:\\models", parent: null, directories: [], truncated: false,
        models: [{ name: "Qwen3-8B.gguf", path: candidate, sizeBytes: 5225374496, architecture: "qwen3", quantization: "Q4_K_M", role: "CHAT", error: null }] });
      return Response.json(options?.method === "PUT" ? { ...initial, settings: JSON.parse(options.body as string) } : initial);
    });
    await act(async () => root.render(<Administration inline close={() => {}} onChanged={() => {}} />));
    await act(async () => button("Refresh models").click());
    expect(host.querySelector('[aria-label="Model configuration"]')).not.toBeNull();
    expect(host.querySelector('[role="dialog"]')).toBeNull();
    const selector = host.querySelector<HTMLSelectElement>("#chatModelSelection")!;
    await act(async () => { selector.value = candidate; selector.dispatchEvent(new Event("change", { bubbles: true })); });
    expect(host.querySelector<HTMLInputElement>("#chatModelPath")!.value).toBe(candidate);
    expect(button("Activate model").disabled).toBe(true);
    expect(fetchMock.mock.calls.some(([, options]) => options?.method)).toBe(false);
    await act(async () => button("Save configuration").click());
    const saved = fetchMock.mock.calls.find(([, options]) => options?.method === "PUT");
    expect(JSON.parse(saved![1].body as string).chatModelPath).toBe(candidate);
    expect(host.querySelector<HTMLInputElement>("#chatModelPath")!.value).toBe(candidate);
    expect(button("Activate model").disabled).toBe(false);
    expect(fetchMock.mock.calls.some(([url]) => url.endsWith("/activate"))).toBe(false);
  });
  it("makes Vulkan optional and preserves long output settings", async () => {
    const backend=host.querySelector<HTMLSelectElement>("#computeBackend");
    expect(backend?.value).toBe("CPU");
    await act(async () => { backend!.value="VULKAN"; backend!.dispatchEvent(new Event("change",{bubbles:true})); });
    expect(host.querySelector<HTMLInputElement>("#gpuLayers")?.value).toBe("99");
    expect(host.querySelector<HTMLInputElement>("#maxTokens")?.value).toBe("512");
  });
  it("saves prompt processing threads separately from generation threads", async () => {
    expect(host.querySelector<HTMLInputElement>("#promptThreads")?.value).toBe("4");
    await change("promptThreads", "24");
    fetchMock.mockImplementation(async (_url: string, options?: RequestInit) =>
      Response.json({ ...initial, settings: JSON.parse(options!.body as string) }));
    await act(async () => { button("Save configuration").click(); });
    const saved=fetchMock.mock.calls.find(([, options]) => options?.method === "PUT");
    expect(JSON.parse(saved![1].body as string)).toMatchObject({ threads: 4, promptThreads: 24 });
  });
  it("opens a separate request log view with request and response details", async () => {
    fetchMock.mockImplementation(async () => Response.json({ items: [], nextCursor: null }));
    await act(async () => { button("Request log").click(); });
    expect(host.textContent).toContain("No matching API calls");
    expect(host.querySelector("#approved-hosts")).toBeNull();
  });
  it("saves approved hosts immediately without activating the model", async () => {
    const input = host.querySelector<HTMLTextAreaElement>("#approved-hosts");
    expect(input).not.toBeNull();
    await act(async () => {
      Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, "value")!.set!.call(input,
        "openjdk.org\ndocs.spring.io");
      input!.dispatchEvent(new Event("input", { bubbles: true }));
    });
    fetchMock.mockImplementation(async (_url: string, options?: RequestInit) =>
      Response.json({ hosts: JSON.parse(options?.body as string).hosts }));
    await act(async () => { button("Save website hosts").click(); });
    expect(host.textContent).toContain("Website hosts saved and applied immediately");
    expect(fetchMock.mock.calls.some(([url, options]) =>
      url === "/api/v1/admin/knowledge-policy" && options?.method === "PUT"
      && JSON.parse(options.body as string).hosts.includes("docs.spring.io"))).toBe(true);
    expect(fetchMock.mock.calls.some(([url]) => url.endsWith("/activate"))).toBe(false);
  });
  it("selects embedded inference without requiring a server executable", async () => {
    const selector = host.querySelector<HTMLSelectElement>("#runtimeMode");
    expect(selector).not.toBeNull();
    await act(async () => {
      selector!.value = "EMBEDDED";
      selector!.dispatchEvent(new Event("change", { bubbles: true }));
    });
    expect(host.querySelector("#llamaExecutable")).toBeNull();
    expect(host.querySelector("#nativeLibraryDirectory")).not.toBeNull();
    expect(button("Activate model").disabled).toBe(true);
  });
  let host: HTMLDivElement, root: Root, fetchMock: ReturnType<typeof vi.fn>;
  beforeEach(async () => {
    (
      globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }
    ).IS_REACT_ACT_ENVIRONMENT = true;
    fetchMock = vi.fn(async (url: string) => Response.json(url.includes("/models/catalog")
      ? { roots: ["D:\\models"], directory: "D:\\models", parent: null, directories: [], models: [], truncated: false }
      : initial));
    vi.stubGlobal("fetch", (url: string, options?: RequestInit) => url === "/api/v1/auth/csrf"
      ? Promise.resolve(Response.json({token:"test-csrf",headerName:"X-CSRF-TOKEN"})) : fetchMock(url,options));
    host = document.createElement("div");
    document.body.appendChild(host);
    root = createRoot(host);
    await act(async () => {
      root.render(<Administration close={() => {}} onChanged={() => {}} />);
    });
  });
  afterEach(async () => {
    await act(async () => root.unmount());
    host.remove();
    vi.unstubAllGlobals();
  });
  const button = (label: string) => {
    const b = Array.from(host.querySelectorAll("button")).find(
      (b) => b.textContent?.trim() === label,
    );
    if (!b) throw new Error(`Missing ${label}`);
    return b;
  };
  async function change(id: string, value: string) {
    await act(async () => {
      const input = host.querySelector<HTMLInputElement>(`#${id}`)!;
      Object.getOwnPropertyDescriptor(
        HTMLInputElement.prototype,
        "value",
      )!.set!.call(input, value);
      input.dispatchEvent(new Event("input", { bubbles: true }));
    });
  }
  it("loads settings, saves exact configuration, then activates and polls runtime", async () => {
    expect(host.querySelector<HTMLInputElement>("#chatModelPath")?.value).toBe(
      initial.settings.chatModelPath,
    );
    await change("chatModelPath", "D:\\models\\replacement.gguf");
    expect(button("Activate model").disabled).toBe(true);
    let saved = initial.settings;
    let activated = false;
    fetchMock.mockImplementation(async (url: string, options?: RequestInit) => {
      if (options?.method === "PUT") {
        saved = JSON.parse(options.body as string);
        return Response.json({ ...initial, settings: saved });
      }
      if (url.endsWith("/activate")) {
        activated = true;
        return Response.json({ activationId: "activation" }, { status: 202 });
      }
      return Response.json({
        ...initial,
        settings: saved,
        runtime: { ...initial.runtime, state: activated ? "READY" : "STOPPED" },
      });
    });
    await act(async () => {
      button("Save configuration").click();
    });
    expect(saved.chatModelPath).toBe("D:\\models\\replacement.gguf");
    expect(button("Activate model").disabled).toBe(false);
    await act(async () => {
      button("Activate model").click();
    });
    await vi.waitFor(() => expect(host.textContent).toContain("Ready"));
    expect(
      fetchMock.mock.calls.some(
        ([url, options]) =>
          url === "/api/v1/admin/config" && options?.method === "PUT",
      ),
    ).toBe(true);
    expect(
      fetchMock.mock.calls.some(
        ([url, options]) =>
          url === "/api/v1/admin/models/activate" && options?.method === "POST",
      ),
    ).toBe(true);
  });
  it("shows activation errors and does not claim readiness", async () => {
    fetchMock.mockImplementation(async () =>
      Response.json({ message: "Runtime is busy" }, { status: 409 }),
    );
    await act(async () => {
      button("Activate model").click();
    });
    expect(host.textContent).toContain("Runtime is busy");
    expect(host.querySelector('[role="status"]')?.textContent).not.toContain(
      "Ready",
    );
  });
  it("keeps activation pending while loading and polls until the runtime is ready", async () => {
    let reads = 0;
    fetchMock.mockImplementation(async (url: string) => {
      if (url.endsWith("/activate"))
        return Response.json({ activationId: "loading" }, { status: 202 });
      return Response.json({
        ...initial,
        runtime: {
          ...initial.runtime,
          state: ++reads === 1 ? "LOADING" : "READY",
        },
      });
    });
    await act(async () => {
      button("Activate model").click();
    });
    expect(button("Loading model…").disabled).toBe(true);
    expect(reads).toBe(1);
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 1100));
    });
    expect(reads).toBe(2);
    expect(host.textContent).toContain("Ready");
    expect(button("Activate model").disabled).toBe(false);
  });
  it("prevents saving a token limit that reaches the context size", async () => {
    await change("maxTokens", "4096");
    await act(async () => {
      host
        .querySelector("#maxTokens")!.closest("form")!
        .dispatchEvent(
          new Event("submit", { bubbles: true, cancelable: true }),
        );
    });
    expect(host.textContent).toContain(
      "Max output tokens must be smaller than context size",
    );
    expect(
      fetchMock.mock.calls.some(([, options]) => options?.method === "PUT"),
    ).toBe(false);
  });
});
