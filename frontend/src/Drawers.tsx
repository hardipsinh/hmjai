import { useEffect, useRef, useState } from "react";
import { BookOpen, ExternalLink, RefreshCw, X } from "lucide-react";
import type { Message, Source } from "./types";
import { api, dateLabel, friendlyError, safeUrl } from "./api";

export function Drawer({
  title,
  close,
  children,
}: {
  title: string;
  close: () => void;
  children: React.ReactNode;
}) {
  const ref = useRef<HTMLElement>(null);
  useEffect(() => {
    const prev = document.activeElement as HTMLElement;
    ref.current?.focus();
    const handler = (e: KeyboardEvent) => {
      if (e.key === "Escape") close();
      if (e.key === "Tab" && ref.current) {
        const items = Array.from(
          ref.current.querySelectorAll<HTMLElement>(
            'button,a[href],input,textarea,select,[tabindex="0"]',
          ),
        ).filter((x) => !x.hasAttribute("disabled"));
        const first = items[0],
          last = items[items.length - 1];
        if (e.shiftKey && document.activeElement === first) {
          e.preventDefault();
          last?.focus();
        } else if (!e.shiftKey && document.activeElement === last) {
          e.preventDefault();
          first?.focus();
        }
      }
    };
    document.addEventListener("keydown", handler);
    return () => {
      document.removeEventListener("keydown", handler);
      prev?.focus();
    };
  }, [close]);
  return (
    <div className="drawer-layer">
      <button
        className="drawer-backdrop"
        onClick={close}
        aria-label={`Close ${title}`}
      />
      <section
        className="drawer"
        role="dialog"
        aria-modal="true"
        aria-label={title}
        ref={ref}
        tabIndex={-1}
      >
        <div className="drawer-header">
          <h2>{title}</h2>
          <button
            className="icon-button"
            onClick={close}
            aria-label="Close panel"
          >
            <X size={20} />
          </button>
        </div>
        {children}
      </section>
    </div>
  );
}
export function DetailsDrawer({
  message,
  close,
}: {
  message: Message;
  close: () => void;
}) {
  const m = message.metadata || {};
  return (
    <Drawer title="Response details" close={close}>
      <p className="drawer-description">
        A closer look at how this response was produced.
      </p>
      <dl className="metadata-list">
        <div>
          <dt>Model</dt>
          <dd>{m.modelVersion || "Not reported"}</dd>
        </div>
        <div>
          <dt>Inference mode</dt>
          <dd>{m.runtimeMode === "EMBEDDED" ? "Embedded in Java" : m.runtimeMode === "SERVER" ? "Local server" : "Not recorded"}</dd>
        </div>
        <div>
          <dt>Response time</dt>
          <dd>
            {typeof m.durationMs === "number"
              ? `${(m.durationMs / 1000).toFixed(2)} seconds`
              : "Not reported"}
          </dd>
        </div>
        <div>
          <dt>Cache</dt>
          <dd>
            {typeof m.cacheHit === "boolean"
              ? m.cacheHit
                ? "Cache hit"
                : "Fresh response"
              : "Not reported"}
          </dd>
        </div>
        <div>
          <dt>Internet used</dt>
          <dd>
            {typeof m.internetUsed === "boolean"
              ? m.internetUsed
                ? "Yes"
                : "No"
              : "Not reported"}
          </dd>
        </div>
        <div>
          <dt>Format</dt>
          <dd>{message.outputFormat || "TEXT"}</dd>
        </div>
        <div>
          <dt>Created</dt>
          <dd>{dateLabel(message.createdAt)}</dd>
        </div>
      </dl>
    </Drawer>
  );
}
interface Job {
  status: string;
  message?: string;
  error?: string;
}
export function KnowledgeDrawer({ close, canManageKnowledge, inline = false }: { close: () => void; canManageKnowledge: boolean; inline?: boolean }) {
  const [sources, setSources] = useState<Source[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [url, setUrl] = useState("");
  const [title, setTitle] = useState("");
  const [text, setText] = useState("");
  const [editing, setEditing] = useState<{ id: string; version: number }>();
  const titleInput = useRef<HTMLInputElement>(null);
  useEffect(() => { if (editing) titleInput.current?.focus(); }, [editing]);
  const [jobId, setJobId] = useState<string>();
  const [job, setJob] = useState<Job>();
  const [adding, setAdding] = useState(false);
  async function load() {
    setLoading(true);
    try {
      setSources(await api<Source[]>("/knowledge/sources"));
      setError("");
    } catch (e) {
      setError(friendlyError(e));
    } finally {
      setLoading(false);
    }
  }
  useEffect(() => {
    void load();
  }, []);
  useEffect(() => {
    if (!jobId) return;
    let live = true;
    let timeout: ReturnType<typeof setTimeout>;
    const poll = async () => {
      try {
        const next = await api<Job>(
          `/knowledge/jobs/${encodeURIComponent(jobId)}`,
        );
        if (!live) return;
        setJob(next);
        if (
          [
            "COMPLETE",
            "COMPLETED",
            "SUCCEEDED",
            "SUCCESS",
            "DONE",
            "EMBEDDING_PENDING",
          ].includes(next.status.toUpperCase())
        ) {
          setAdding(false);
          setUrl("");
          void load();
        } else if (
          ["FAILED", "CANCELLED"].includes(next.status.toUpperCase())
        ) {
          setAdding(false);
        } else {
          timeout = setTimeout(poll, 1500);
        }
      } catch (e) {
        if (live) {
          setError(friendlyError(e));
          setAdding(false);
        }
      }
    };
    void poll();
    return () => {
      live = false;
      clearTimeout(timeout);
    };
  }, [jobId]);
  async function ingest(e: React.FormEvent) {
    e.preventDefault();
    if (!canManageKnowledge) return;
    if (!safeUrl(url) || !url.toLowerCase().startsWith("https://")) {
      setError("Enter a valid HTTPS URL.");
      return;
    }
    setAdding(true);
    setError("");
    setJob(undefined);
    setJobId(undefined);
    try {
      const result = await api<{ jobId: string }>("/knowledge/sources", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ url }),
      });
      setJobId(result.jobId);
    } catch (e) {
      setError(friendlyError(e));
      setAdding(false);
    }
  }
  async function saveText(e: React.FormEvent) {
    e.preventDefault();
    if (!canManageKnowledge || adding) return;
    if (!title.trim() || !text.trim()) {
      setError("Enter a title and the text to save.");
      return;
    }
    setAdding(true);
    setError("");
    setJob(undefined);
    setJobId(undefined);
    try {
      const result = await api<{ jobId: string }>(editing ? `/knowledge/text/${encodeURIComponent(editing.id)}` : "/knowledge/text", {
        method: editing ? "PUT" : "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ title: title.trim(), text: text.trim(), ...(editing ? { version: editing.version } : {}) }),
      });
      setTitle("");
      setText("");
      setEditing(undefined);
      setJobId(result.jobId);
    } catch (e) {
      setError(friendlyError(e));
      setAdding(false);
    }
  }
  async function editText(source: Source) {
    if (!canManageKnowledge || adding) return;
    if ((title.trim() || text.trim()) && !window.confirm("Replace the unsaved text in the editor with this entry?")) return;
    setAdding(true);
    setError("");
    try {
      const entry = await api<{ id: string; title: string; text: string; version: number }>(`/knowledge/text/${encodeURIComponent(source.id)}`);
      setTitle(entry.title);
      setText(entry.text);
      setEditing({ id: entry.id, version: entry.version });
    } catch (failure) { setError(friendlyError(failure)); }
    finally { setAdding(false); }
  }
  const content = <>
      <p className="drawer-description">
        {canManageKnowledge ? <>Save your own text or add a web page to the shared local knowledge library.
        Saved knowledge can be used in offline answers; this does not train model weights.
        Web page ingestion requires network access. Approve its exact
        website hostname in Administration → Configuration → Knowledge access before adding the page.</>
          : <>Browse saved approved sources for your conversations. Saved knowledge can be used offline. An administrator can add sources to this library.</>}
      </p>
      {canManageKnowledge && <form className="ingestion-form text-ingestion" onSubmit={saveText}>
        <h3>{editing ? "Edit text" : "Add text"}</h3>
        <p className="field-help">Paste facts, policies, notes, or question-and-answer examples. Saving needs no internet.
          This publishes shared knowledge immediately; add only information appropriate for all users.</p>
        <label htmlFor="source-title">Title</label>
        <input id="source-title" ref={titleInput} required maxLength={200} value={title} disabled={adding}
          onChange={(e) => setTitle(e.target.value)} placeholder="For example: Company leave policy" />
        <label htmlFor="source-text">Knowledge text</label>
        <textarea id="source-text" required maxLength={100000} rows={10} value={text} disabled={adding}
          onChange={(e) => setText(e.target.value)} placeholder="Enter the information the assistant should use…" />
        <small className="muted">{text.length.toLocaleString()} / 100,000 characters · Stored locally and indexed in the background</small>
        <button type="submit" className="primary-button" disabled={adding || !title.trim() || !text.trim()}>
          {adding ? "Processing source…" : editing ? "Save changes" : "Save text to library"}
        </button>
        {editing && <>
          <p className="field-help">Editing version {editing.version}. Saving replaces this entry and rebuilds its local index. Other entries are kept.</p>
          <button type="button" disabled={adding} onClick={() => { setEditing(undefined); setTitle(""); setText(""); setError(""); }}>Cancel editing</button>
        </>}
      </form>}
      {canManageKnowledge && <form className="ingestion-form" onSubmit={ingest}>
        <h3>Add web page</h3>
        <label htmlFor="source-url">Web page URL</label>
        <input
          id="source-url"
          type="url"
          required
          value={url}
          onChange={(e) => setUrl(e.target.value)}
          placeholder="https://example.com/article"
        />
        <button type="submit" className="primary-button" disabled={adding}>
          {adding ? "Adding source…" : "Add to library"}
        </button>
      </form>}
      {canManageKnowledge && job && (
        <p className="job-status" role="status">
          Ingestion: {job.status.toLowerCase().replaceAll("_", " ")}
          {job.message ? ` — ${job.message}` : ""}
          {job.error ? ` — ${job.error}` : ""}
        </p>
      )}
      {error && (
        <p className="error-text" role="alert">
          {error}
        </p>
      )}
      <div className="library-heading">
        <h3>Saved sources</h3>
        <button
          className="icon-button"
          onClick={() => void load()}
          aria-label="Refresh knowledge sources"
        >
          <RefreshCw size={16} />
        </button>
      </div>
      {loading ? (
        <p className="muted">Loading sources…</p>
      ) : sources.length ? (
        <ul className="knowledge-list">
          {sources.map((s) => (
            <li key={s.id}>
              <BookOpen size={18} />
              <div>
                {s.url.startsWith("urn:hmjai:text:") ? <span className="local-source-title">{s.title || "Saved text"}</span> : <a
                  href={safeUrl(s.url)}
                  target="_blank"
                  rel="noopener noreferrer"
                >
                  {s.title || s.url}
                  <ExternalLink size={12} />
                </a>}
                <small>{s.url.startsWith("urn:hmjai:text:") ? "Local text · Saved" : "Retrieved"} {dateLabel(s.retrievedAt)}</small>
                {canManageKnowledge && s.url.startsWith("urn:hmjai:text:") && <button type="button" disabled={adding}
                  aria-label={`Edit ${s.title || "saved text"}`} onClick={() => void editText(s)}>Edit text</button>}
              </div>
            </li>
          ))}
        </ul>
      ) : (
        <p className="empty-library">
          Your library is empty.
          <br />
          {canManageKnowledge ? "Add a source to give your conversations more context." : "An administrator can add approved sources for your conversations."}
        </p>
      )}
    </>;
  return inline ? <section className="console-panel inline-knowledge" aria-label="Knowledge library"><h2>Knowledge library</h2>{content}</section>
    : <Drawer title="Knowledge library" close={close}>{content}</Drawer>;
}
