import { useEffect, useRef, useState } from "react";
import { FolderOpen, RefreshCw } from "lucide-react";
import { api, friendlyError } from "./api";

interface ModelFile {
  name: string;
  path: string;
  sizeBytes: number;
  architecture: string | null;
  quantization: string | null;
  role: "CHAT" | "EMBEDDING" | "UNSUPPORTED";
  error: string | null;
}
interface Catalog {
  roots: string[];
  directory: string;
  parent: string | null;
  directories: { name: string; path: string }[];
  models: ModelFile[];
  truncated: boolean;
}

export function modelFilename(path: string) {
  return path.split(/[\\/]/).pop() || "None selected";
}
function modelDescription(model: ModelFile) {
  const size = model.sizeBytes >= 1024 ** 3
    ? `${(model.sizeBytes / 1024 ** 3).toFixed(2)} GiB`
    : `${(model.sizeBytes / 1024 ** 2).toFixed(1)} MiB`;
  return [model.name, size, model.architecture, model.quantization].filter(Boolean).join(" · ");
}

export default function ModelPicker({ chatPath, embeddingPath, savedChatPath, savedEmbeddingPath, busy, onSelect }: {
  chatPath: string;
  embeddingPath: string;
  savedChatPath: string;
  savedEmbeddingPath: string;
  busy: boolean;
  onSelect: (role: "CHAT" | "EMBEDDING", path: string) => void;
}) {
  const [catalog, setCatalog] = useState<Catalog>();
  const [directory, setDirectory] = useState<string>();
  const [revision, setRevision] = useState(0);
  const [browsing, setBrowsing] = useState(false);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const request = useRef<AbortController | null>(null);

  useEffect(() => {
    const controller = new AbortController();
    request.current = controller;
    setLoading(true);
    setError("");
    void api<Catalog>(`/admin/models/catalog${directory ? `?directory=${encodeURIComponent(directory)}` : ""}`, { signal: controller.signal })
      .then((next) => {
        if (controller.signal.aborted) return;
        if (!Array.isArray(next.roots) || !Array.isArray(next.directories) || !Array.isArray(next.models) || typeof next.directory !== "string") {
          throw new Error("The server returned an invalid model listing. Retry model discovery.");
        }
        setCatalog(next);
      })
      .catch((cause: unknown) => {
        if (!controller.signal.aborted) setError(friendlyError(cause));
      })
      .finally(() => {
        if (!controller.signal.aborted) setLoading(false);
      });
    return () => controller.abort();
  }, [directory, revision]);

  const disabled = busy || loading || !!error;
  function navigate(path: string) {
    if (busy || loading) return;
    setDirectory(path);
    setRevision((value) => value + 1);
  }
  function select(role: "CHAT" | "EMBEDDING", path: string) {
    if (disabled) return;
    if (role === "EMBEDDING" && !path) onSelect(role, "");
    else if (catalog?.models.some((model) => model.path === path && model.role === role && !model.error)) onSelect(role, path);
  }
  function closeBrowser() {
    request.current?.abort();
    setLoading(false);
    setBrowsing(false);
  }

  return <section className="model-picker" aria-label="Local model selection">
    <div className="model-picker-heading">
      <div><h4>Available local models</h4><p>Choose a GGUF file, save configuration, then activate when ready.</p></div>
      <div className="model-picker-actions">
        <button type="button" className="secondary-button" disabled={busy || loading} onClick={() => setRevision((value) => value + 1)}><RefreshCw size={14} />Refresh models</button>
        <button type="button" className="secondary-button" disabled={busy || loading || browsing} onClick={() => setBrowsing(true)}><FolderOpen size={14} />Browse / Select</button>
      </div>
    </div>
    {loading && <p className="field-help" role="status">Scanning local model folder…</p>}
    {error && <div className="model-picker-error"><p className="error-text" role="alert">{error}</p><button type="button" className="secondary-button" disabled={busy || loading} onClick={() => setRevision((value) => value + 1)}>Retry model discovery</button></div>}
    {catalog && <>
      <p className="model-folder-path">Model folder: <code>{catalog.directory}</code></p>
      {browsing && <div className="model-folder-browser" aria-label="Browse model folders">
        <div className="model-picker-actions"><h4>Browse approved model folders</h4><button type="button" className="secondary-button" disabled={busy} onClick={closeBrowser}>Close browser</button></div>
        <label htmlFor="modelRoot">Approved model root</label>
        <select id="modelRoot" disabled={busy || loading} value={catalog.roots.find((root) => catalog.directory === root || catalog.directory.startsWith(`${root.replace(/[\\/]$/, "")}/`) || catalog.directory.startsWith(`${root.replace(/[\\/]$/, "")}\\`)) || ""} onChange={(event) => navigate(event.target.value)}>
          {catalog.roots.map((root) => <option key={root} value={root}>{root}</option>)}
        </select>
        <div className="model-folder-list">
          {catalog.parent && <button type="button" className="secondary-button" disabled={busy || loading} onClick={() => navigate(catalog.parent!)}>↑ Parent folder</button>}
          {catalog.directories.map((folder) => <button type="button" className="secondary-button" disabled={busy || loading} key={folder.path} onClick={() => navigate(folder.path)}><FolderOpen size={14} />{folder.name}</button>)}
          {!catalog.directories.length && <p className="field-help">No subfolders in this folder.</p>}
        </div>
        <p className="field-help">Files stay on the server. Select a model below; no upload is needed.</p>
      </div>}
      {(["CHAT", "EMBEDDING"] as const).map((role) => {
        const path = role === "CHAT" ? chatPath : embeddingPath;
        const saved = role === "CHAT" ? savedChatPath : savedEmbeddingPath;
        const models = catalog.models.filter((model) => model.role === role && !model.error);
        const id = role === "CHAT" ? "chatModelSelection" : "embeddingModelSelection";
        return <div className="model-role-selection" key={role}>
          <label htmlFor={id}>{role === "CHAT" ? "Choose chat model" : "Choose embedding model (optional)"}</label>
          <select id={id} value={path} disabled={disabled} onChange={(event) => select(role, event.target.value)}>
            <option value="">{role === "CHAT" ? "Select a chat model" : "None — use lexical retrieval"}</option>
            {path && !models.some((model) => model.path === path) && <option value={path}>Selected: {modelFilename(path)} (outside this listing)</option>}
            {models.map((model) => <option key={model.path} value={model.path}>{modelDescription(model)}</option>)}
          </select>
          {!models.length && <p className="field-help">No compatible {role === "CHAT" ? "chat" : "embedding"} models found in this folder.</p>}
          <p className="model-selection-summary"><strong>Selected:</strong> {modelFilename(path)}<br /><strong>Saved:</strong> {modelFilename(saved)}</p>
        </div>;
      })}
      {catalog.models.some((model) => model.error || model.role === "UNSUPPORTED") && <details className="model-rejected-files"><summary>Unavailable files ({catalog.models.filter((model) => model.error || model.role === "UNSUPPORTED").length})</summary><ul>{catalog.models.filter((model) => model.error || model.role === "UNSUPPORTED").map((model) => <li key={model.path}>{model.name}: {model.error || "Unsupported model architecture"}</li>)}</ul></details>}
      {catalog.truncated && <p className="field-help" role="status">This folder has more files than can be listed. Browse a subfolder to narrow the results.</p>}
    </>}
  </section>;
}
