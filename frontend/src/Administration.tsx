import { useEffect, useRef, useState } from "react";
import { Check, Copy, Cpu, RefreshCw } from "lucide-react";
import { Drawer } from "./Drawers";
import { api, friendlyError } from "./api";
import WebsiteHosts from "./WebsiteHosts";
import RequestLog from "./RequestLog";
import ModelPicker from "./ModelPicker";

interface Settings {
  runtimeMode: "SERVER" | "EMBEDDED";
  nativeLibraryDirectory: string;
  llamaExecutable: string;
  chatModelPath: string;
  embeddingModelPath: string;
  contextSize: number;
  maxTokens: number;
  threads: number;
  promptThreads: number;
  computeBackend: "CPU" | "VULKAN";
  gpuLayers: number;
  gpuDevice: string;
  requestTimeoutSeconds: number;
}
interface Configuration {
  settings: Settings;
  runtime: {
    state: "STOPPED" | "LOADING" | "READY" | "ERROR";
    managed: boolean;
    error: string | null;
    modelVersion: string;
    modelFingerprint: string;
    runtimeMode: "SERVER" | "EMBEDDED";
  };
}
const numericFields = [
  {
    key: "contextSize",
    label: "Context size",
    min: 512,
    max: 32768,
    help: "Total token budget",
  },
  {
    key: "maxTokens",
    label: "Max output tokens",
    min: 16,
    max: 4096,
    help: "Maximum response length",
  },
  {
    key: "threads",
    label: "CPU threads",
    min: 1,
    max: 32,
    help: "Inference worker threads",
  },
  {
    key: "promptThreads",
    label: "Prompt processing threads",
    min: 1,
    max: 32,
    help: "Threads used to read the prompt; tune separately from answer generation",
  },
  {
    key: "requestTimeoutSeconds",
    label: "Request timeout",
    min: 10,
    max: 600,
    help: "Seconds per request",
  },
] as const;
const stateLabels = {
  STOPPED: "Stopped",
  LOADING: "Loading model",
  READY: "Ready",
  ERROR: "Runtime error",
};

export default function Administration({
  close,
  onChanged,
  inline = false,
}: {
  close: () => void;
  onChanged: () => void;
  inline?: boolean;
}) {
  const [config, setConfig] = useState<Configuration>();
  const [settings, setSettings] = useState<Settings>();
  const [loading, setLoading] = useState(true);
  const [pending, setPending] = useState<"save" | "activate" | "stop">();
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [copied, setCopied] = useState(false);
  const [view, setView] = useState<"settings" | "calls">("settings");
  const alive = useRef(true);
  const timer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  const changed = useRef(onChanged);
  useEffect(() => {
    changed.current = onChanged;
  }, [onChanged]);
  const dirty =
    !!settings &&
    !!config &&
    (Object.keys(settings) as (keyof Settings)[]).some(
      (key) => settings[key] !== config.settings[key],
    );
  const busy = !!pending || config?.runtime.state === "LOADING";

  async function poll() {
    try {
      const next = await api<Configuration>("/admin/config");
      if (!alive.current) return;
      setConfig(next);
      if (next.runtime.state === "LOADING")
        timer.current = setTimeout(() => void poll(), 1000);
      else {
        setPending(undefined);
        changed.current();
        if (next.runtime.state === "READY")
          setNotice("Model is ready. New requests will use the active model.");
      }
    } catch (e) {
      if (alive.current) {
        setError(friendlyError(e));
        setPending(undefined);
      }
    }
  }
  async function load() {
    setLoading(true);
    setError("");
    try {
      const next = await api<Configuration>("/admin/config");
      if (!alive.current) return;
      setConfig(next);
      setSettings(next.settings);
      if (next.runtime.state === "LOADING")
        timer.current = setTimeout(() => void poll(), 1000);
    } catch (e) {
      if (alive.current) setError(friendlyError(e));
    } finally {
      if (alive.current) setLoading(false);
    }
  }
  useEffect(() => {
    alive.current = true;
    void load();
    return () => {
      alive.current = false;
      clearTimeout(timer.current);
    };
  }, []);
  async function save(e: React.FormEvent) {
    e.preventDefault();
    if (!settings || busy) return;
    setError("");
    setNotice("");
    if (!settings.chatModelPath.trim() || (settings.runtimeMode === "SERVER" && !settings.llamaExecutable.trim()) || (settings.runtimeMode === "EMBEDDED" && !settings.nativeLibraryDirectory.trim())) {
      setError("Enter the chat GGUF path and the executable or native library directory required by the selected mode.");
      return;
    }
    for (const field of numericFields) {
      const value = settings[field.key];
      if (!Number.isInteger(value) || value < field.min || value > field.max) {
        setError(
          `${field.label} must be a whole number from ${field.min} to ${field.max}.`,
        );
        return;
      }
    }
    if (settings.maxTokens >= settings.contextSize) {
      setError("Max output tokens must be smaller than context size.");
      return;
    }
    setPending("save");
    try {
      const next = await api<Configuration>("/admin/config", {
        method: "PUT",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(settings),
      });
      if (alive.current) {
        setConfig(next);
        setSettings(next.settings);
        setNotice(
          "Configuration saved. Activate the model to apply these settings.",
        );
      }
    } catch (e) {
      if (alive.current) setError(friendlyError(e));
    } finally {
      if (alive.current) setPending(undefined);
    }
  }
  async function action(kind: "activate" | "stop") {
    if (busy || !config || dirty) return;
    setPending(kind);
    setError("");
    setNotice("");
    clearTimeout(timer.current);
    try {
      await api(`/admin/models/${kind}`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: "{}",
      });
      if (!alive.current) return;
      if (kind === "activate")
        setConfig((prev) =>
          prev
            ? {
                ...prev,
                runtime: { ...prev.runtime, state: "LOADING", error: null },
              }
            : prev,
        );
      await poll();
    } catch (e) {
      if (alive.current) {
        setError(friendlyError(e));
        setPending(undefined);
      }
    }
  }
  async function copyFingerprint() {
    try {
      await navigator.clipboard.writeText(
        config?.runtime.modelFingerprint || "",
      );
      setCopied(true);
    } catch {
      setError(
        "Could not copy the fingerprint. Select the full value from the field below.",
      );
    }
  }

  const content = <>
      <p className="drawer-description">
        Configure the local llama.cpp runtime and choose the GGUF files on this
        computer. Saving configuration and activating a model are separate
        steps.
      </p>
      {!inline && <nav className="admin-tabs" aria-label="Administration views">
        <button type="button" aria-pressed={view === "settings"} onClick={() => setView("settings")}>Configuration</button>
        <button type="button" aria-pressed={view === "calls"} onClick={() => setView("calls")}>Request log</button>
      </nav>}
      {!inline && view === "calls" ? <RequestLog /> : loading ? (
        <p className="muted" role="status">
          Loading configuration…
        </p>
      ) : config && settings ? (
        <>
          <WebsiteHosts />
          <section className="admin-runtime" aria-label="Active runtime">
            <div className="admin-runtime-title">
              <Cpu size={19} />
              <h3>Local runtime</h3>
              <span
                className={`runtime-state ${config.runtime.state.toLowerCase()}`}
                role="status"
              >
                {stateLabels[config.runtime.state]}
              </span>
            </div>
            <dl>
              <div>
                <dt>Active model</dt>
                <dd>
                  {config.runtime.state === "READY"
                    ? config.runtime.modelVersion || "Not reported"
                    : "No active model"}
                </dd>
              </div>
              <div>
                <dt>Active inference mode</dt>
                <dd>{config.runtime.state === "READY" ? (config.runtime.runtimeMode === "EMBEDDED" ? "Embedded in Java" : "Local server") : "No active runtime"}</dd>
              </div>
              <div>
                <dt>Management</dt>
                <dd>
                  {config.runtime.managed ? "Managed by HMJ AI" : "Not managed"}
                </dd>
              </div>
            </dl>
            {config.runtime.modelFingerprint && (
              <div className="fingerprint">
                <label htmlFor="model-fingerprint">
                  {config.runtime.state === "READY"
                    ? "Active model fingerprint"
                    : "Configured model fingerprint"}
                </label>
                <div>
                  <input
                    id="model-fingerprint"
                    readOnly
                    value={config.runtime.modelFingerprint}
                    title={config.runtime.modelFingerprint}
                  />
                  <button
                    className="icon-button"
                    onClick={() => void copyFingerprint()}
                    aria-label="Copy full model fingerprint"
                  >
                    {copied ? <Check size={15} /> : <Copy size={15} />}
                  </button>
                </div>
              </div>
            )}
            {config.runtime.error && (
              <p className="error-text" role="alert">
                {config.runtime.error}
              </p>
            )}
          </section>
          <form className="admin-form" onSubmit={save}>
            <h3>Inference mode</h3>
            <label htmlFor="runtimeMode">Runtime mode</label>
            <select id="runtimeMode" value={settings.runtimeMode} disabled={busy}
              onChange={(e) => setSettings({ ...settings, runtimeMode: e.target.value as Settings["runtimeMode"],
                nativeLibraryDirectory: settings.nativeLibraryDirectory || settings.llamaExecutable.replace(/[\\/][^\\/]+$/, "") })}>
              <option value="EMBEDDED">Embedded in Java — direct native calls</option>
              <option value="SERVER">Local server — separate llama.cpp process</option>
            </select>
            <p className="field-help">{settings.runtimeMode === "EMBEDDED"
              ? "Loads the pinned llama.cpp b11960 libraries in the Java process. No internal inference HTTP server. Native library changes require a Java restart after the first load."
              : "Runs a managed local llama.cpp server on loopback. Your saved executable path is retained when switching modes."}</p>
            <h3>Compute device</h3>
            <label htmlFor="computeBackend">Acceleration</label>
            <select id="computeBackend" value={settings.computeBackend || "CPU"} disabled={busy}
              onChange={(e) => setSettings({ ...settings, computeBackend: e.target.value as Settings["computeBackend"],
                gpuLayers: e.target.value === "VULKAN" ? settings.gpuLayers || 99 : 0 })}>
              <option value="CPU">CPU</option>
              <option value="VULKAN">Vulkan GPU — Intel, AMD or NVIDIA</option>
            </select>
            {settings.computeBackend === "VULKAN" && <>
              <label htmlFor="gpuLayers">GPU layers</label>
              <input id="gpuLayers" type="number" min={1} max={99} step={1} required disabled={busy}
                value={settings.gpuLayers} onChange={(e) => setSettings({ ...settings, gpuLayers: Number(e.target.value) })} />
              <label htmlFor="gpuDevice">GPU device</label>
              <input id="gpuDevice" value={settings.gpuDevice} placeholder="Vulkan0 (automatic)" disabled={busy}
                onChange={(e) => setSettings({ ...settings, gpuDevice: e.target.value })} />
              <p className="field-help">Requires the pinned Vulkan native libraries and a compatible graphics driver. 99 offloads all available model layers. Embeddings use CPU. GPU speed depends on your hardware; output length stays unchanged.</p>
            </>}
            <h3>Model files</h3>
            <ModelPicker chatPath={settings.chatModelPath} embeddingPath={settings.embeddingModelPath}
              savedChatPath={config.settings.chatModelPath} savedEmbeddingPath={config.settings.embeddingModelPath}
              busy={busy} onSelect={(role, path) => {
                if (busy) return;
                setSettings((current) => current ? { ...current, [role === "CHAT" ? "chatModelPath" : "embeddingModelPath"]: path } : current);
              }} />
            <p className="field-help">
              Advanced paths are also available below. The backend validates local model files before saving.
            </p>
            {settings.runtimeMode === "SERVER" ? <>
            <label htmlFor="llamaExecutable">llama.cpp server executable</label>
            <input
              id="llamaExecutable"
              value={settings.llamaExecutable}
              disabled={busy}
              onChange={(e) =>
                setSettings({ ...settings, llamaExecutable: e.target.value })
              }
              placeholder="D:\llama\llama-server.exe"
              autoComplete="off"
              spellCheck={false}
            />
            </> : <>
              <label htmlFor="nativeLibraryDirectory">Native library directory</label>
              <input id="nativeLibraryDirectory" value={settings.nativeLibraryDirectory} disabled={busy}
                onChange={(e) => setSettings({ ...settings, nativeLibraryDirectory: e.target.value })}
                placeholder="D:\\llama-b11960" autoComplete="off" spellCheck={false} />
            </>}
            <label htmlFor="chatModelPath">Chat model GGUF — advanced path</label>
            <input
              id="chatModelPath"
              value={settings.chatModelPath}
              disabled={busy}
              onChange={(e) =>
                setSettings({ ...settings, chatModelPath: e.target.value })
              }
              placeholder="D:\models\qwen3-4b.gguf"
              autoComplete="off"
              spellCheck={false}
            />
            <label htmlFor="embeddingModelPath">
              Embedding model GGUF — advanced path <span>Optional</span>
            </label>
            <input
              id="embeddingModelPath"
              value={settings.embeddingModelPath}
              disabled={busy}
              onChange={(e) =>
                setSettings({ ...settings, embeddingModelPath: e.target.value })
              }
              placeholder="Leave empty to use lexical retrieval"
              autoComplete="off"
              spellCheck={false}
            />
            <h3 className="runtime-settings-title">Runtime settings</h3>
            <div className="numeric-settings">
              {numericFields.map((field) => (
                <div key={field.key}>
                  <label htmlFor={field.key}>{field.label}</label>
                  <input
                    id={field.key}
                    type="number"
                    min={field.min}
                    max={field.max}
                    step={1}
                    required
                    disabled={busy}
                    value={
                      Number.isNaN(settings[field.key])
                        ? ""
                        : settings[field.key]
                    }
                    onChange={(e) =>
                      setSettings({
                        ...settings,
                        [field.key]:
                          e.target.value === "" ? NaN : Number(e.target.value),
                      })
                    }
                  />
                  <small>{field.help}</small>
                </div>
              ))}
            </div>
            <button
              className="primary-button save-config"
              type="submit"
              disabled={busy || !dirty}
            >
              {pending === "save" ? "Saving…" : "Save configuration"}
            </button>
            <p className="field-help">
              {dirty
                ? "Unsaved changes. Save before activating the model."
                : "Saved settings are ready to activate."}
            </p>
          </form>
          <div className="runtime-actions">
            <button
              className="primary-button"
              onClick={() => void action("activate")}
              disabled={busy || dirty}
            >
              {pending === "activate" || config.runtime.state === "LOADING"
                ? "Loading model…"
                : "Activate model"}
            </button>
            <button
              className="secondary-button"
              onClick={() => void action("stop")}
              disabled={
                busy ||
                dirty ||
                !config.runtime.managed ||
                config.runtime.state === "STOPPED"
              }
            >
              {pending === "stop" ? "Stopping…" : "Stop runtime"}
            </button>
          </div>
          <p className="field-help">
            Activation loads the saved model and applies runtime settings. Wait
            for Ready before sending a request.
          </p>
        </>
      ) : null}
      {notice && (
        <p className="admin-notice" role="status">
          {notice}
        </p>
      )}
      {error && (
        <p className="error-text" role="alert">
          {error}
        </p>
      )}
      {error && config && config.runtime.state === "LOADING" && (
        <button
          className="secondary-button"
          onClick={() => {
            clearTimeout(timer.current);
            setError("");
            void poll();
          }}
        >
          <RefreshCw size={15} />
          Retry runtime status
        </button>
      )}
      {!loading && !config && (
        <button className="secondary-button" onClick={() => void load()}>
          <RefreshCw size={15} />
          Retry configuration
        </button>
      )}
    </>;
  return inline ? <section className="console-panel inline-configuration" aria-label="Model configuration"><h2>Configuration</h2>{content}</section>
    : <Drawer title="Administration" close={close}>{content}</Drawer>;
}
