import { useEffect, useRef, useState, type FormEvent, type ReactNode } from "react";
import { api, friendlyError, HttpError } from "./api";
import type { Account } from "./types";

const pendingGuest: Account = { id: "session-pending", username: "Guest session", role: "USER", guest: true };

export default function AuthPortal({ admin, children }: {
  admin: boolean;
  children: (user: Account, logout: () => Promise<void>, signIn: () => void, ready: boolean) => ReactNode;
}) {
  const [user, setUser] = useState<Account>();
  const [loading, setLoading] = useState(true);
  const [signInOpen, setSignInOpen] = useState(false);
  const [register, setRegister] = useState(false);
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [sessionEpoch, setSessionEpoch] = useState(0);
  const dialog = useRef<HTMLElement>(null);
  const authRevision = useRef(0);
  const guestRequest = useRef<Promise<Account> | null>(null);

  useEffect(() => {
    let alive = true;
    let checking = false;
    const controller = new AbortController();
    const check = async () => {
      if (checking) return;
      checking = true;
      const revision = authRevision.current;
      const current = () => alive && revision === authRevision.current;
      try {
        const account = await api<Account>("/auth/me", { signal: controller.signal });
        if (current()) setUser(account);
      } catch (failure) {
        if (!current()) return;
        if (failure instanceof HttpError && failure.status === 401) {
          setUser(undefined);
          if (!admin) {
            try {
              const pending = api<Account>("/auth/guest", { method: "POST", signal: controller.signal });
              guestRequest.current = pending;
              const guest = await pending;
              if (current()) { setUser(guest); setError(""); }
              await api("/auth/csrf", { signal: controller.signal });
            } catch (guestFailure) { if (current()) setError(friendlyError(guestFailure)); }
          }
        } else setError(friendlyError(failure));
      } finally {
        checking = false;
        if (current()) setLoading(false);
      }
    };
    void check();
    const visible = () => { if (document.visibilityState === "visible") void check(); };
    const expire = () => {
      authRevision.current++;
      setUser(undefined); setPassword(""); setUsername("");
      setError(admin ? "Your session ended. Please sign in again." : "Your session ended. Starting a new guest session.");
      setSessionEpoch((previous) => previous + 1);
    };
    const focus = () => void check();
    window.addEventListener("session-expired", expire);
    window.addEventListener("focus", focus);
    document.addEventListener("visibilitychange", visible);
    return () => {
      alive = false; controller.abort();
      window.removeEventListener("session-expired", expire);
      window.removeEventListener("focus", focus);
      document.removeEventListener("visibilitychange", visible);
    };
  }, [admin, sessionEpoch]);

  useEffect(() => {
    if (!signInOpen) return;
    const previous = document.activeElement as HTMLElement | null;
    dialog.current?.querySelector<HTMLInputElement>("input")?.focus();
    return () => previous?.focus();
  }, [signInOpen]);

  function closeSignIn() {
    if (busy) return;
    setSignInOpen(false); setUsername(""); setPassword(""); setError(""); setRegister(false);
  }
  async function logout() {
    if (busy) return;
    authRevision.current++;
    setBusy(true); setError("");
    try {
      await api("/auth/logout", { method: "POST" });
      setUser(undefined); setUsername(""); setPassword(""); setSignInOpen(false);
      setSessionEpoch((previous) => previous + 1);
    } catch (failure) {
      if (failure instanceof HttpError && failure.status === 401) {
        setUser(undefined); setSessionEpoch((previous) => previous + 1);
      } else setError(friendlyError(failure));
    } finally { setBusy(false); }
  }
  async function submit(event: FormEvent) {
    event.preventDefault(); if (busy) return; setBusy(true); setError("");
    const revision = ++authRevision.current;
    try {
      // A response guard cannot undo a session cookie mutation. Finish automatic
      // guest setup before sending an explicit authentication request.
      try { await guestRequest.current; } catch { /* Explicit login may recover a failed guest setup. */ }
      const account = await api<Account>(register ? "/auth/register" : "/auth/login", {
        method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ username, password }),
      });
      authRevision.current++;
      setPassword(""); setUsername(""); setUser(account); setSignInOpen(false); setRegister(false);
    } catch (failure) {
      setError(friendlyError(failure));
      if (!admin && revision === authRevision.current) {
        try {
          // Guest setup may have completed after its state update was invalidated
          // by this submission. Read the active actor rather than restoring a stale one.
          const account = await api<Account>("/auth/me");
          if (revision === authRevision.current) setUser(account);
        } catch { /* Keep the authentication error visible if session recovery fails. */ }
      }
    }
    finally { setBusy(false); }
  }
  const form = <>
    <div className="welcome-mark" aria-hidden="true">h.</div>
    <p className="auth-eyebrow">HMJ AI {admin ? "ADMINISTRATION" : "WORKSPACE"}</p>
    <h1 id="auth-heading">{admin ? "Admin sign in" : register ? "Create your account" : "Sign in"}</h1>
    <p>{admin ? "Manage models, inspect API calls, and monitor your Spring service." : "Sign in to keep your private conversation history accessible across sessions."}</p>
    <form className="ingestion-form" onSubmit={(event) => void submit(event)}>
      <label htmlFor="username">Username</label>
      <input id="username" value={username} disabled={busy} required minLength={3} maxLength={64} autoComplete="username" onChange={(event) => setUsername(event.target.value)} />
      <label htmlFor="password">Password</label>
      <input id="password" value={password} disabled={busy} type="password" required minLength={register ? 8 : undefined} autoComplete={register ? "new-password" : "current-password"} onChange={(event) => setPassword(event.target.value)} />
      {register && <p className="field-help">Use 8 or more characters, up to 72 UTF-8 bytes. Usernames use letters, numbers, underscores, periods, or hyphens.</p>}
      {error && <p className="error-text" role="alert">{error}</p>}
      <button className="primary-button" disabled={busy}>{busy ? "Please wait…" : register ? "Register" : "Sign in"}</button>
    </form>
    {!admin && <><button className="auth-switch" disabled={busy} onClick={() => { setRegister(!register); setError(""); setPassword(""); }}>{register ? "Back to sign in" : "Create an account"}</button>
      <div className="guest-entry"><button className="secondary-button" type="button" disabled={busy} onClick={closeSignIn}>Return to chat</button>
        <p className="field-help">Guest history is private and available only during this session. Signing out or restarting the server ends access.</p>
      </div></>}
    {admin && <a href="/">Return to chat</a>}
  </>;
  if (admin) {
    if (loading) return <main className="auth-page"><p role="status">Checking your session…</p></main>;
    if (user?.role === "ADMIN") return <>{error && <p className="session-error error-text" role="alert">{error}</p>}{children(user, logout, () => {}, true)}</>;
    if (user && !user.guest) return <main className="auth-page"><section className="auth-card">
      <div className="welcome-mark">h.</div><h1>Administrator access required</h1>
      <p>You are signed in as {user.username}. Sign in with an administrator account to open this console.</p>
      {error && <p className="error-text" role="alert">{error}</p>}
      <button className="primary-button" disabled={busy} onClick={() => void logout()}>Sign out</button><a href="/">Return to chat</a>
    </section></main>;
    return <main className="auth-page"><section className="auth-card">{form}</section></main>;
  }
  return <>
    <div className="authenticated-content" inert={signInOpen}>{children(user || pendingGuest, logout, () => { setError(""); setSignInOpen(true); }, !!user)}</div>
    {error && !signInOpen && <div className="session-error error-text" role="alert">{error} {!user && <button className="secondary-button" onClick={() => setSessionEpoch((previous) => previous + 1)}>Retry session</button>}</div>}
    {signInOpen && <div className="auth-dialog-layer">
      <button className="auth-dialog-backdrop" aria-label="Return to chat" disabled={busy} onClick={closeSignIn} />
      <section ref={dialog} className="auth-card auth-dialog" role="dialog" aria-modal="true" aria-labelledby="auth-heading" onKeyDown={(event) => {
        if (event.key === "Escape") { event.preventDefault(); closeSignIn(); }
        if (event.key !== "Tab") return;
        const items = dialog.current?.querySelectorAll<HTMLElement>("button:not(:disabled),input:not(:disabled),a[href]");
        if (!items?.length) return;
        const first = items[0], last = items[items.length - 1];
        if (event.shiftKey && document.activeElement === first) { event.preventDefault(); last.focus(); }
        if (!event.shiftKey && document.activeElement === last) { event.preventDefault(); first.focus(); }
      }}>{form}</section>
    </div>}
  </>;
}
