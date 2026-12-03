import { useEffect, useRef, useState } from "react";
import { api, dateLabel, friendlyError } from "./api";

interface Call {
  id: string; startedAt: string; method: string; path: string;
  httpStatus: number | null; outcome: string; durationMs: number | null;
}
interface Page { items: Call[]; nextCursor: string | null }
interface Detail {
  call: Call; requestBody: string; responseBody: string;
  requestTruncated: boolean; responseTruncated: boolean; responseType: string;
}
function body(value: string) {
  if (!value) return "No body captured.";
  try { return JSON.stringify(JSON.parse(value), null, 2); } catch { return value; }
}
export default function RequestLog() {
  const [items, setItems] = useState<Call[]>([]);
  const [cursor, setCursor] = useState<string | null>(null);
  const [path, setPath] = useState("");
  const [outcome, setOutcome] = useState("");
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [selected, setSelected] = useState<string>();
  const [detail, setDetail] = useState<Detail>();
  const [detailError, setDetailError] = useState("");
  const filters = useRef({ path: "", outcome: "" });
  const requests = useRef<AbortController | undefined>(undefined);
  const details = useRef<AbortController | undefined>(undefined);
  async function load(before?: string) {
    requests.current?.abort();
    const controller = new AbortController();
    requests.current = controller;
    setLoading(true);
    setError("");
    const params = new URLSearchParams(filters.current);
    if (before) params.set("before", before);
    try {
      const result = await api<Page>(`/admin/calls?${params}`, { signal: controller.signal });
      if (!controller.signal.aborted) {
        setItems((previous) => before ? [...previous, ...result.items] : result.items);
        setCursor(result.nextCursor);
      }
    } catch (failure) {
      if (!controller.signal.aborted) setError(friendlyError(failure));
    } finally {
      if (!controller.signal.aborted) setLoading(false);
    }
  }
  async function inspect(id: string) {
    details.current?.abort();
    const controller = new AbortController();
    details.current = controller;
    setSelected(id);
    setDetail(undefined);
    setDetailError("");
    try {
      const result = await api<Detail>(`/admin/calls/${id}`, { signal: controller.signal });
      if (!controller.signal.aborted) setDetail(result);
    } catch (failure) {
      if (!controller.signal.aborted) setDetailError(friendlyError(failure));
    }
  }
  useEffect(() => {
    void load();
    return () => { requests.current?.abort(); details.current?.abort(); };
  }, []);
  return <section className="request-log" aria-label="API request log">
    <h3>API calls</h3>
    <p className="field-help">Inspect requests from the chat UI and connected systems, including failures.
      Health polls and this log’s own reads are excluded. Bodies are captured up to 32 KB per side;
      headers are omitted and common JSON credential fields are redacted. Prompt text is retained locally.</p>
    <form className="call-filters" onSubmit={(event) => {
      event.preventDefault(); filters.current = { path: path.trim(), outcome };
      setSelected(undefined); setDetail(undefined); details.current?.abort(); void load();
    }}>
      <label htmlFor="call-path">Endpoint contains</label>
      <input id="call-path" value={path} maxLength={200} placeholder="/v1/responses"
        onChange={(event) => setPath(event.target.value)} />
      <label htmlFor="call-outcome">Outcome</label>
      <select id="call-outcome" value={outcome} onChange={(event) => setOutcome(event.target.value)}>
        <option value="">All outcomes</option>
        {["RUNNING", "SUCCEEDED", "FAILED", "CANCELLED", "TIMEOUT", "INTERRUPTED"].map((value) =>
          <option key={value} value={value}>{value.toLowerCase()}</option>)}
      </select>
      <div className="call-actions">
        <button className="primary-button" type="submit" disabled={loading}>Search calls</button>
        <button className="secondary-button" type="button" onClick={() => void load()} disabled={loading}>Refresh calls</button>
      </div>
    </form>
    {error && <p className="error-text" role="alert">{error}</p>}
    {loading && <p className="field-help" role="status">Loading API calls…</p>}
    {!loading && !error && items.length === 0 && <p className="field-help">No matching API calls.</p>}
    <ol className="call-list">
      {items.map((call) => <li key={call.id}>
        <button type="button" className={`call-row ${selected === call.id ? "selected" : ""}`}
          aria-pressed={selected === call.id} onClick={() => void inspect(call.id)}>
          <span className="call-route"><b>{call.method}</b> {call.path}</span>
          <span className={`call-outcome ${call.outcome.toLowerCase()}`}>{call.outcome.toLowerCase()}</span>
          <span className="call-facts">{dateLabel(call.startedAt)} · HTTP {call.httpStatus ?? "pending"}
            {call.durationMs !== null ? ` · ${call.durationMs.toLocaleString()} ms` : ""}</span>
        </button>
      </li>)}
    </ol>
    {cursor && <button className="secondary-button" type="button" disabled={loading}
      onClick={() => void load(cursor)}>Load older calls</button>}
    {selected && <section className="call-detail" aria-label="Selected API call">
      <h3>Request / response</h3>
      {detailError ? <><p className="error-text" role="alert">{detailError}</p>
        <button className="secondary-button" onClick={() => void inspect(selected)}>Retry call details</button></>
        : !detail ? <p role="status">Loading call details…</p> : <>
          <p className="field-help">Call ID: <code>{detail.call.id}</code><br />
            {detail.call.method} {detail.call.path}<br />
            Outcome: {detail.call.outcome.toLowerCase()} · HTTP {detail.call.httpStatus ?? "pending"}
            {detail.call.durationMs !== null ? ` · ${detail.call.durationMs} ms` : ""}<br />
            Content type: {detail.responseType || "Not reported"}</p>
          {detail.call.outcome === "RUNNING" && <button className="secondary-button"
            onClick={() => void inspect(selected)}>Refresh call details</button>}
          <h4>Request body {detail.requestTruncated && <span>(truncated)</span>}</h4>
          <pre aria-label="Request body">{body(detail.requestBody)}</pre>
          <h4>Response body {detail.responseTruncated && <span>(truncated)</span>}</h4>
          <pre aria-label="Response body">{body(detail.responseBody)}</pre>
        </>}
    </section>}
    <p className="field-help">Retention: 7 days and the most recent 10,000 calls, with periodic cleanup.
      Requests interrupted by a server restart are marked interrupted.</p>
  </section>;
}
