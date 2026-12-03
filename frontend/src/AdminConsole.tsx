import { lazy, Suspense, useEffect, useRef, useState, type FormEvent } from "react";
import { api, friendlyError, HttpError } from "./api";
import RequestLog from "./RequestLog";
import { KnowledgeDrawer } from "./Drawers";
import type { Account } from "./types";
const Administration = lazy(() => import("./Administration"));
const Learning = lazy(() => import("./Learning"));
const WebSources = lazy(() => import("./WebSources"));

interface SystemState {
  application: { name: string; pid: number; uptimeMs: number; javaVersion: string };
  runtime: { available: boolean; active: number; waiting: number; model?: string; runtimeMode?: string; computeBackend?: string };
  memory: { heapUsedBytes: number; heapMaxBytes: number; nonHeapUsedBytes: number };
  restart: { supported: boolean; inProgress: boolean; reason: string | null };
}
const diagnostics = ["health", "info", "metrics", "loggers", "threaddump", "mappings", "scheduledtasks", "caches", "conditions", "configprops", "env", "beans", "flyway", "httpexchanges"];

function UserAccounts() {
  const [users, setUsers] = useState<Account[]>([]);
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [role, setRole] = useState<"USER" | "ADMIN">("USER");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  useEffect(() => {
    const controller = new AbortController();
    void api<Account[]>("/admin/users", { signal: controller.signal }).then(setUsers)
      .catch((failure) => { if (!controller.signal.aborted) setError(friendlyError(failure)); });
    return () => controller.abort();
  }, []);
  async function create(event: FormEvent) {
    event.preventDefault(); if (busy) return; setBusy(true); setError(""); setNotice("");
    try {
      const account = await api<Account>("/admin/users", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ username, password, role }) });
      setUsers((previous) => [...previous, account]); setUsername(""); setPassword(""); setNotice(`Account created for ${account.username}.`);
    } catch (failure) { setError(friendlyError(failure)); }
    finally { setBusy(false); }
  }
  return <section className="console-panel"><h2>User accounts</h2><p className="field-help">Create an account for a colleague, or let them register from the chat sign in page. Each account has private conversation history.</p>
    <form className="ingestion-form account-form" onSubmit={(event) => void create(event)}>
      <label htmlFor="new-username">Username</label><input id="new-username" value={username} required minLength={3} maxLength={64} autoComplete="off" onChange={(event) => setUsername(event.target.value)} />
      <label htmlFor="new-password">Initial password</label><input id="new-password" type="password" value={password} required minLength={8} autoComplete="new-password" onChange={(event) => setPassword(event.target.value)} />
      <p className="field-help">Use at least 8 characters, up to 72 UTF-8 bytes.</p>
      <label htmlFor="new-role">Access</label><select id="new-role" value={role} onChange={(event) => setRole(event.target.value as "USER" | "ADMIN")}><option value="USER">User</option><option value="ADMIN">Administrator</option></select>
      <button className="primary-button" disabled={busy}>{busy ? "Creating…" : "Create user"}</button>
    </form>
    {error && <p className="error-text" role="alert">{error}</p>}{notice && <p className="admin-notice" role="status">{notice}</p>}
    <div className="user-table"><table><caption>Accounts</caption><thead><tr><th>Username</th><th>Access</th></tr></thead><tbody>{users.map((user) => <tr key={user.id}><td>{user.username}</td><td>{user.role === "ADMIN" ? "Administrator" : "User"}</td></tr>)}</tbody></table></div>
  </section>;
}

function SystemDiagnostics() {
  const [system, setSystem] = useState<SystemState>();
  const [error, setError] = useState("");
  const [confirm, setConfirm] = useState(false);
  const [restarting, setRestarting] = useState(false);
  const [notice, setNotice] = useState("");
  const [endpoint, setEndpoint] = useState("health");
  const [output, setOutput] = useState("");
  const [diagnosticBusy, setDiagnosticBusy] = useState(false);
  const alive = useRef(true);
  const timer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  async function refresh(signal?: AbortSignal) {
    try { const next = await api<SystemState>("/admin/system", { signal }); if (alive.current) { setSystem(next); setError(""); } }
    catch (failure) { if (alive.current && !signal?.aborted) setError(friendlyError(failure)); }
  }
  useEffect(() => {
    alive.current = true; const controller = new AbortController(); if (!restarting) void refresh(controller.signal);
    const interval = setInterval(() => { if (!restarting) void refresh(controller.signal); }, 10000);
    return () => { alive.current = false; controller.abort(); clearInterval(interval); clearTimeout(timer.current); };
  }, [restarting]);
  async function inspect() {
    setDiagnosticBusy(true); setOutput("");
    try { const result = await api<unknown>(`/actuator/${endpoint}`); if (alive.current) setOutput(JSON.stringify(result, null, 2)); }
    catch (failure) { if (alive.current) setOutput(friendlyError(failure)); }
    finally { if (alive.current) setDiagnosticBusy(false); }
  }
  async function restart() {
    setConfirm(false); setRestarting(true); setError(""); setNotice("Restarting Spring server. Waiting for the service to return… You may need to sign in again.");
    try { await api("/admin/system/restart", { method: "POST" }); }
    catch (failure) { setRestarting(false); setNotice(""); setError(friendlyError(failure)); return; }
    let attempts = 0; let sawUnavailable = false;
    const poll = async () => {
      if (!alive.current) return;
      attempts++;
      try {
        await api("/auth/csrf", { signal: AbortSignal.timeout(4000) });
        await api<Account>("/auth/me", { signal: AbortSignal.timeout(4000) });
        if (sawUnavailable) { setRestarting(false); setNotice("Spring server is available again."); void refresh(); return; }
      } catch (failure) {
        if (!alive.current) return;
        if (failure instanceof HttpError && failure.status === 401) { window.dispatchEvent(new Event("session-expired")); return; }
        sawUnavailable = true;
      }
      if (!alive.current) return;
      if (attempts >= 60) { setRestarting(false); setNotice(""); setError("The server has not returned yet. Check the service process, then refresh this page."); return; }
      timer.current = setTimeout(() => void poll(), 2000);
    };
    timer.current = setTimeout(() => void poll(), 3000);
  }
  const blocked = !system || !system.restart.supported || system.restart.inProgress || system.runtime.active > 0 || system.runtime.waiting > 0 || restarting;
  return <section className="console-panel"><div className="console-section-heading"><h2>Spring service</h2><button className="secondary-button" disabled={restarting} onClick={() => void refresh()}>Refresh system</button></div>
    {error && <p className="error-text" role="alert">{error}</p>}
    {system && <dl className="system-grid">
      <div><dt>Process</dt><dd>{system.application.name} · PID {system.application.pid}</dd></div>
      <div><dt>Uptime</dt><dd>{Math.floor(system.application.uptimeMs / 60000)} minutes</dd></div>
      <div><dt>Java</dt><dd>{system.application.javaVersion}</dd></div>
      <div><dt>Local runtime</dt><dd>{system.runtime.available ? "Available" : "Unavailable"} · {system.runtime.runtimeMode} · {system.runtime.computeBackend}</dd></div>
      <div><dt>Requests</dt><dd>{system.runtime.active} active · {system.runtime.waiting} waiting</dd></div>
      <div><dt>Heap memory</dt><dd>{Math.round(system.memory.heapUsedBytes / 1048576)} / {Math.round(system.memory.heapMaxBytes / 1048576)} MB</dd></div>
    </dl>}
    <div className="restart-card"><h3>Restart Spring server</h3><p className="field-help">Restarts the application process. Chat and administration will be briefly unavailable, and in-memory sessions end. Active or waiting generation requests must finish first.</p>
      {system?.restart.reason && <p className="field-help">{system.restart.reason}</p>}
      {confirm ? <div role="group" aria-label="Confirm server restart"><p>Restart the Spring service now?</p><button className="primary-button" disabled={blocked} onClick={() => void restart()}>Confirm restart</button> <button className="secondary-button" onClick={() => setConfirm(false)}>Cancel</button></div>
        : <button className="secondary-button" disabled={blocked} onClick={() => setConfirm(true)}>{restarting ? "Restarting…" : "Restart Spring server"}</button>}
      {notice && <p className="admin-notice" role="status">{notice}</p>}
    </div>
    <div className="console-section-heading"><h2>Spring management</h2><a href="/actuator" target="_blank" rel="noopener noreferrer">Open Actuator index ↗</a></div>
    <p className="field-help">Read service health, metrics, configuration, and thread diagnostics. Available endpoints depend on the running service.</p>
    <div className="diagnostic-controls"><label htmlFor="diagnostic-endpoint">Diagnostic</label><select id="diagnostic-endpoint" value={endpoint} onChange={(event) => setEndpoint(event.target.value)}>{diagnostics.map((name) => <option key={name}>{name}</option>)}</select><button className="primary-button" disabled={diagnosticBusy || restarting} onClick={() => void inspect()}>{diagnosticBusy ? "Loading…" : "Inspect diagnostic"}</button></div>
    {output && <pre className="diagnostic-output" aria-label="Spring diagnostic response">{output}</pre>}
  </section>;
}

export default function AdminConsole({ user, logout }: { user: Account; logout: () => Promise<void> }) {
  const [tab, setTab] = useState("API Logs");
  return <div className="admin-console"><header className="console-header"><a className="console-brand" href="/">h. <span>HMJ AI</span></a><div><h1>Administration</h1><p>Models, request logs, accounts, and Spring diagnostics</p></div><div className="console-account"><span>{user.username}</span><a href="/">Open chat ↗</a><button className="secondary-button" onClick={() => void logout()}>Sign out</button></div></header>
    <main className="console-main"><nav className="admin-tabs" aria-label="Administration sections">{["API Logs", "Configuration", "Knowledge Library", "Web Sources", "Learning", "Users", "Management"].map((name) => <button key={name} aria-pressed={tab === name} onClick={() => setTab(name)}>{name}</button>)}</nav>
      {tab === "Web Sources" && <Suspense fallback={<p className="loading-message" role="status">Loading web sources…</p>}><WebSources /></Suspense>}
      {tab === "Learning" && <Suspense fallback={<p className="loading-message" role="status">Loading learning workspace…</p>}><Learning /></Suspense>}
      {tab === "API Logs" && <RequestLog />}
      {tab === "Users" && <UserAccounts />}
      {tab === "Management" && <SystemDiagnostics />}
      {tab === "Knowledge Library" && <KnowledgeDrawer inline canManageKnowledge close={() => {}} />}
      {tab === "Configuration" && <Suspense fallback={<p className="loading-message" role="status">Loading model configuration…</p>}><Administration inline close={() => {}} onChanged={() => {}} /></Suspense>}
    </main>
  </div>;
}
