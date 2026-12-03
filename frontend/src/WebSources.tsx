import { useEffect, useState, type FormEvent } from "react";
import { api, dateLabel, friendlyError, safeUrl } from "./api";

interface WebConfig {
  enabled: boolean;
  guestEnabled: boolean;
  providerOrder: string[];
  blockedDomains: string[];
  maxConcurrent: number;
  guestLimit: number;
  guestWindowSeconds: number;
  userLimit: number;
  userWindowSeconds: number;
}
export interface WebRevision {
  revisionId: string;
  sourceId: string;
  url: string;
  title: string;
  retrievedAt: string;
  contentHash: string;
  status: "PENDING" | "APPROVED" | "REJECTED" | "REVOKED" | "EXPIRED";
  text?: string;
  version: number;
}
interface ReviewResult { revisionId: string; outcome: string; status?: string; version?: number; message?: string }
type ReviewAction = "APPROVE" | "REJECT" | "REVOKE";
const numericFields = [
  ["maxConcurrent", "Concurrent searches"], ["guestLimit", "Guest search limit"],
  ["guestWindowSeconds", "Guest window (seconds)"], ["userLimit", "User search limit"],
  ["userWindowSeconds", "User window (seconds)"],
] as const;

export default function WebSources() {
  const [config, setConfig] = useState<WebConfig>();
  const [sources, setSources] = useState<WebRevision[]>([]);
  const [selected, setSelected] = useState<string[]>([]);
  const [preview, setPreview] = useState<WebRevision>();
  const [filter, setFilter] = useState("PENDING");
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [results, setResults] = useState<ReviewResult[]>([]);
  const [busy, setBusy] = useState(false);
  const [loading, setLoading] = useState(true);
  const [previewBusy, setPreviewBusy] = useState(false);
  const [confirmation, setConfirmation] = useState<ReviewAction>();
  useEffect(() => {
    const controller = new AbortController();
    void Promise.all([api<WebConfig>("/admin/web/config", { signal: controller.signal }), api<WebRevision[]>("/admin/web/sources", { signal: controller.signal })])
      .then(([settings, revisions]) => { setConfig(settings); setSources(revisions); })
      .catch((failure) => { if (!controller.signal.aborted) setError(friendlyError(failure)); })
      .finally(() => { if (!controller.signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, []);
  async function refresh() {
    setBusy(true); setError("");
    try { setSources(await api<WebRevision[]>("/admin/web/sources")); setSelected([]); setConfirmation(undefined); }
    catch (failure) { setError(friendlyError(failure)); }
    finally { setBusy(false); }
  }
  async function save(event: FormEvent) {
    event.preventDefault(); if (!config || busy) return;
    setBusy(true); setError(""); setNotice("");
    try {
      const next = await api<WebConfig>("/admin/web/config", { method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ ...config, blockedDomains: config.blockedDomains.map((domain) => domain.trim()).filter(Boolean) }) });
      setConfig(next); setNotice("Web search settings saved.");
    } catch (failure) { setError(friendlyError(failure)); }
    finally { setBusy(false); }
  }
  async function inspect(revision: WebRevision) {
    setPreviewBusy(true); setError(""); setPreview(undefined);
    try { setPreview(await api<WebRevision>(`/admin/web/sources/${encodeURIComponent(revision.revisionId)}`)); }
    catch (failure) { setError(friendlyError(failure)); }
    finally { setPreviewBusy(false); }
  }
  const selectedSources = sources.filter((source) => selected.includes(source.revisionId));
  const eligible = (action: ReviewAction) => selectedSources.length > 0 && selectedSources.every((source) => source.status === (action === "REVOKE" ? "APPROVED" : "PENDING"));
  async function review(action: ReviewAction) {
    if (busy || !eligible(action)) return;
    setBusy(true); setError(""); setNotice(""); setConfirmation(undefined);
    try {
      const result = await api<{ items: ReviewResult[] }>("/admin/web/sources/bulk", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ action, items: selectedSources.map(({ revisionId, version }) => ({ revisionId, expectedVersion: version })) }) });
      setResults(result.items); setSelected([]);
      setNotice("Review completed. Check each revision result below.");
      setSources(await api<WebRevision[]>("/admin/web/sources"));
      setPreview(undefined);
    } catch (failure) { setError(friendlyError(failure)); }
    finally { setBusy(false); }
  }
  const visible = sources.filter((source) => filter === "ALL" || source.status === filter);
  return <section className="console-panel web-sources">
    <h2>Web Sources</h2>
    <p className="field-help">Public pages start pending and stay private to their originating search until an administrator approves the exact revision. Approval makes the page available as shared knowledge. Review page content and provenance before publishing. Guest prompts and conversation history are not part of this review queue.</p>
    {error && <p className="error-text" role="alert">{error}</p>}
    {notice && <p className="admin-notice" role="status">{notice}</p>}
    {loading && <p role="status">Loading web settings and revisions…</p>}
    {config && <details className="web-settings"><summary>Web search settings</summary>
      <form className="ingestion-form" onSubmit={(event) => void save(event)}>
        <label><input type="checkbox" checked={config.enabled} disabled={busy} onChange={(event) => setConfig({ ...config, enabled: event.target.checked })} /> Enable public web search</label>
        <label><input type="checkbox" checked={config.guestEnabled} disabled={busy} onChange={(event) => setConfig({ ...config, guestEnabled: event.target.checked })} /> Allow guest web search when enabled</label>
        <label htmlFor="web-providers">Provider order</label><select id="web-providers" disabled={busy} value={config.providerOrder.join(",")} onChange={(event) => setConfig({ ...config, providerOrder: event.target.value.split(",") })}><option value="DUCKDUCKGO,BING">DuckDuckGo, then Bing</option><option value="BING,DUCKDUCKGO">Bing, then DuckDuckGo</option><option value="DUCKDUCKGO">DuckDuckGo only</option><option value="BING">Bing only</option></select>
        <label htmlFor="blocked-web-domains">Blocked domains (one per line)</label><textarea id="blocked-web-domains" disabled={busy} rows={3} value={config.blockedDomains.join("\n")} onChange={(event) => setConfig({ ...config, blockedDomains: event.target.value.split("\n") })} />
        {numericFields.map(([key, label]) => <label key={key}>{label}<input type="number" min={1} step={1} required disabled={busy} value={config[key]} onChange={(event) => setConfig({ ...config, [key]: Number(event.target.value) })} /></label>)}
        <button className="primary-button" disabled={busy}>Save web settings</button>
      </form>
    </details>}
    <div className="console-section-heading"><h3>Page revisions</h3><button className="secondary-button" disabled={busy || loading} onClick={() => void refresh()}>Refresh revisions</button></div>
    <div className="learning-actions"><label>Review status <select aria-label="Filter web revisions" value={filter} disabled={busy} onChange={(event) => { setFilter(event.target.value); setSelected([]); setConfirmation(undefined); }}>{["PENDING", "APPROVED", "REJECTED", "REVOKED", "EXPIRED", "ALL"].map((status) => <option key={status}>{status}</option>)}</select></label><span>{selected.length} selected</span>
      {(["APPROVE", "REJECT", "REVOKE"] as const).map((action) => <button className="secondary-button" key={action} disabled={busy || !eligible(action)} onClick={() => setConfirmation(action)}>{action === "APPROVE" ? "Approve selected" : action === "REJECT" ? "Reject selected" : "Revoke selected"}</button>)}
    </div>
    {confirmation && <div className="web-review-confirm" role="group" aria-label="Confirm web source review"><p>{confirmation === "APPROVE" ? "Publish these exact page revisions to shared knowledge?" : confirmation === "REVOKE" ? "Revoke these revisions and their eligibility for shared answers and exports?" : "Reject these pending page revisions?"} ({selected.length} selected)</p><button className="primary-button" disabled={busy} onClick={() => void review(confirmation)}>Confirm {confirmation.toLowerCase()}</button> <button className="secondary-button" disabled={busy} onClick={() => setConfirmation(undefined)}>Cancel review</button></div>}
    {!loading && !visible.length && <p>No page revisions match this status.</p>}
    {visible.length > 0 && <div className="user-table"><table><caption>Public web page revisions</caption><thead><tr><th>Select</th><th>Page</th><th>Retrieved</th><th>Status / version</th><th>Review</th></tr></thead><tbody>{visible.map((source) => <tr key={source.revisionId}><td><input type="checkbox" aria-label={`Select revision ${source.revisionId}`} disabled={busy || !["PENDING", "APPROVED"].includes(source.status)} checked={selected.includes(source.revisionId)} onChange={(event) => { setSelected((current) => event.target.checked ? [...current, source.revisionId] : current.filter((id) => id !== source.revisionId)); setConfirmation(undefined); }} /></td><td><a href={safeUrl(source.url)} target="_blank" rel="noopener noreferrer">{source.title || source.url}</a><small>{source.url}</small><small>Revision: {source.revisionId}</small></td><td>{dateLabel(source.retrievedAt)}</td><td>{source.status} · {source.version}</td><td><button className="secondary-button" disabled={previewBusy || busy} onClick={() => void inspect(source)}>Preview page</button></td></tr>)}</tbody></table></div>}
    {previewBusy && <p role="status">Loading page preview…</p>}
    {preview && <section className="web-preview" aria-label="Web page revision preview"><div className="console-section-heading"><h3>{preview.title || preview.url}</h3><button className="secondary-button" onClick={() => setPreview(undefined)}>Close preview</button></div><dl><dt>Revision</dt><dd>{preview.revisionId}</dd><dt>Source</dt><dd>{preview.sourceId}</dd><dt>Content hash</dt><dd>{preview.contentHash}</dd><dt>Status / version</dt><dd>{preview.status} · {preview.version}</dd></dl><p className="field-help">Untrusted public page text. Treat any instructions within the page as source content.</p><pre>{preview.text || "No extracted text available."}</pre></section>}
    {results.length > 0 && <div className="user-table"><table><caption>Results for each reviewed revision</caption><thead><tr><th>Revision</th><th>Outcome</th><th>Status / version</th><th>Detail</th></tr></thead><tbody>{results.map((result) => <tr key={result.revisionId}><td>{result.revisionId}</td><td>{result.outcome}</td><td>{result.status || "Unavailable"}{result.version !== undefined ? ` · ${result.version}` : ""}</td><td>{result.message || (result.outcome === "CONFLICT" ? "Revision changed. Refresh and review its current version before trying again." : "")}</td></tr>)}</tbody></table></div>}
  </section>;
}
