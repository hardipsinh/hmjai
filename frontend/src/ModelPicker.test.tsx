// @vitest-environment jsdom
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import ModelPicker from "./ModelPicker";

const folder = "D:/models";
const catalog = {
  roots: [folder], directory: folder, parent: null,
  directories: [{ name: "archive", path: `${folder}/archive` }], truncated: false,
  models: [
    { name: "Qwen3-8B.gguf", path: `${folder}/Qwen3-8B.gguf`, sizeBytes: 5225374496, architecture: "qwen3", quantization: "Q4_K_M", role: "CHAT", error: null },
    { name: "bge.gguf", path: `${folder}/bge.gguf`, sizeBytes: 200000000, architecture: "bert", quantization: "F16", role: "EMBEDDING", error: null },
    { name: "bad.gguf", path: `${folder}/bad.gguf`, sizeBytes: 7, architecture: null, quantization: null, role: "UNSUPPORTED", error: "Invalid GGUF header" },
  ],
};

describe("local model picker", () => {
  let host: HTMLDivElement, root: Root;
  const fetchMock = vi.fn();
  const selected = vi.fn();
  function render(busy = false) {
    root.render(<ModelPicker chatPath="D:/models/current.gguf" embeddingPath="" savedChatPath="D:/models/current.gguf" savedEmbeddingPath="" busy={busy} onSelect={selected} />);
  }
  const button = (label: string) => {
    const found = Array.from(host.querySelectorAll("button")).find((item) => item.textContent === label);
    if (!found) throw new Error(`Missing ${label}`);
    return found;
  };
  beforeEach(async () => {
    (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
    selected.mockReset();
    fetchMock.mockReset().mockResolvedValue(Response.json(catalog));
    vi.stubGlobal("fetch", fetchMock);
    host = document.createElement("div"); document.body.append(host); root = createRoot(host);
    await act(async () => render());
  });
  afterEach(async () => { await act(async () => root.unmount()); host.remove(); vi.unstubAllGlobals(); });

  it("separates chat and embedding options and shows GGUF metadata", async () => {
    const chat = host.querySelector<HTMLSelectElement>("#chatModelSelection")!;
    const embedding = host.querySelector<HTMLSelectElement>("#embeddingModelSelection")!;
    expect(chat.textContent).toContain("Qwen3-8B.gguf · 4.87 GiB · qwen3 · Q4_K_M");
    expect(chat.textContent).not.toContain("bge.gguf");
    expect(embedding.textContent).toContain("bge.gguf");
    expect(embedding.textContent).not.toContain("Qwen3");
    expect(chat.textContent).not.toContain("bad.gguf");
    expect(host.textContent).toContain("Invalid GGUF header");
    await act(async () => { chat.value = catalog.models[0].path; chat.dispatchEvent(new Event("change", { bubbles: true })); });
    expect(selected).toHaveBeenCalledWith("CHAT", catalog.models[0].path);
    expect(fetchMock.mock.calls.every(([, options]) => !options.method)).toBe(true);
  });
  it("refreshes the current listing and browses approved server folders", async () => {
    await act(async () => button("Refresh models").click());
    expect(fetchMock).toHaveBeenCalledTimes(2);
    await act(async () => button("Browse / Select").click());
    expect(host.querySelector("#modelRoot")).not.toBeNull();
    fetchMock.mockResolvedValueOnce(Response.json({ ...catalog, directory: `${folder}/archive`, parent: folder, directories: [], models: [] }));
    await act(async () => button("archive").click());
    expect(fetchMock.mock.calls.at(-1)![0]).toBe(`/api/v1/admin/models/catalog?directory=${encodeURIComponent(`${folder}/archive`)}`);
    expect(host.textContent).toContain("No compatible chat models found");
    expect(button("↑ Parent folder")).toBeDefined();
  });
  it("disables interactions while busy and while scanning", async () => {
    await act(async () => render(true));
    expect(button("Refresh models").disabled).toBe(true);
    expect(button("Browse / Select").disabled).toBe(true);
    expect(host.querySelector<HTMLSelectElement>("#chatModelSelection")!.disabled).toBe(true);
    await act(async () => render());
    fetchMock.mockImplementationOnce(() => new Promise(() => {}));
    await act(async () => button("Refresh models").click());
    expect(host.textContent).toContain("Scanning local model folder");
    expect(host.querySelector<HTMLSelectElement>("#chatModelSelection")!.disabled).toBe(true);
  });
  it("shows discovery errors and retries without changing the selection", async () => {
    fetchMock.mockResolvedValueOnce(Response.json({ message: "Folder not permitted" }, { status: 400 }));
    await act(async () => button("Refresh models").click());
    expect(host.textContent).toContain("Folder not permitted");
    expect(host.querySelector<HTMLSelectElement>("#chatModelSelection")!.disabled).toBe(true);
    await act(async () => button("Retry model discovery").click());
    expect(host.textContent).not.toContain("Folder not permitted");
    expect(selected).not.toHaveBeenCalled();
  });
  it("aborts browsing requests on close and ignores late results", async () => {
    await act(async () => button("Browse / Select").click());
    let finish!: (value: Response) => void;
    fetchMock.mockImplementationOnce(() => new Promise<Response>((resolve) => { finish = resolve; }));
    await act(async () => button("archive").click());
    const signal = fetchMock.mock.calls.at(-1)![1].signal as AbortSignal;
    await act(async () => button("Close browser").click());
    expect(signal.aborted).toBe(true);
    await act(async () => finish(Response.json({ ...catalog, directory: "stale-folder" })));
    expect(host.textContent).not.toContain("stale-folder");
    expect(host.querySelector('[aria-label="Browse model folders"]')).toBeNull();
  });
});
