import { lazy, Suspense, useCallback, useEffect, useRef, useState } from "react";
import {
  ArrowUpRight,
  ChevronRight,
  Menu,
  RefreshCw,
  ShieldCheck,
  AlertCircle,
} from "lucide-react";
import Sidebar from "./Sidebar";
import Composer from "./Composer";
import MessageView from "./MessageView";
import AuthPortal from "./AuthPortal";
import { DetailsDrawer } from "./Drawers";
import { api, apiFetch, friendlyError } from "./api";
import { consumeEvents, RunGuard, TokenBatcher } from "./stream";
import type { Account, Conversation, LearningCapabilities, Message, Mode, Result, Status, WebCapabilities } from "./types";

const AdminConsole = lazy(() => import("./AdminConsole"));

const suggestions = [
  {
    title: "Make something clearer",
    text: "Explain a complex idea in simple terms.",
  },
  {
    title: "Find a fresh perspective",
    text: "Help me explore a problem from different perspectives.",
  },
  {
    title: "Turn thoughts into a plan",
    text: "Help me turn an idea into a practical step-by-step plan.",
  },
];

export default function App() {
  const admin = /^\/admin(?:\/|$)/.test(window.location.pathname);
  return <AuthPortal admin={admin}>{(user, logout, signIn, ready) => admin
    ? <Suspense fallback={<p className="loading-message" role="status">Opening administration…</p>}><AdminConsole user={user} logout={logout} /></Suspense>
    : <ChatApp key={user.id} user={user} logout={logout} signIn={signIn} ready={ready} />}</AuthPortal>;
}

function ChatApp({ user, logout, signIn, ready }: { user: Account; logout: () => Promise<void>; signIn: () => void; ready: boolean }) {
  const [web, setWeb] = useState<WebCapabilities>();
  const [searchQuery, setSearchQuery] = useState("");
  useEffect(() => {
    if (!ready) return;
    const controller = new AbortController();
    void api<WebCapabilities>("/web/capabilities", { signal: controller.signal }).then(setWeb).catch(() => { /* Web search remains unavailable until capabilities are confirmed. */ });
    return () => controller.abort();
  }, [ready]);
  const webAvailable = web?.enabled === true && (!user.guest || web.guestEnabled === true);
  const [learning, setLearning] = useState<LearningCapabilities>();
  const [recordForLearning, setRecordForLearning] = useState(false);
  const [useExamples, setUseExamples] = useState(false);
  useEffect(() => {
    if (!ready) return;
    const controller = new AbortController();
    void api<LearningCapabilities>("/learning/capabilities", { signal: controller.signal })
      .then(setLearning).catch(() => { /* Older services have no learning endpoints. Keep capture and examples off. */ });
    return () => controller.abort();
  }, [ready]);
  const [status, setStatus] = useState<Status>();
  const [statusError, setStatusError] = useState("");
  const [conversations, setConversations] = useState<Conversation[]>([]);
  const [historyLoading, setHistoryLoading] = useState(true);
  const [historyError, setHistoryError] = useState("");
  const [active, setActive] = useState<string>();
  const activeRef = useRef<string | undefined>(undefined);
  useEffect(() => {
    activeRef.current = active;
  }, [active]);
  const [messages, setMessages] = useState<Message[]>([]);
  const [text, setText] = useState("");
  const [mode, setMode] = useState<Mode>("OFFLINE");
  const [running, setRunning] = useState(false);
  const [loadingMessages, setLoadingMessages] = useState(false);
  const [error, setError] = useState("");
  const [navOpen, setNavOpen] = useState(false);
  const [details, setDetails] = useState<Message>();
  const guard = useRef(new RunGuard());
  const request = useRef<
    { controller: AbortController; requestId?: string; tokens?: TokenBatcher } | undefined
  >(undefined);
  const end = useRef<HTMLDivElement>(null);
  const closeDetails = useCallback(() => setDetails(undefined), []);
  async function loadStatus() {
    try {
      setStatus(await api<Status>("/status"));
      setStatusError("");
    } catch (e) {
      setStatus(undefined);
      setStatusError(friendlyError(e));
    }
  }
  async function loadHistory() {
    try {
      setConversations(await api<Conversation[]>("/conversations"));
      setHistoryError("");
    } catch (e) {
      setHistoryError(friendlyError(e));
    } finally {
      setHistoryLoading(false);
    }
  }
  useEffect(() => {
    if (!ready) return;
    void loadStatus();
    void loadHistory();
    return () => {
      guard.current.invalidate();
      request.current?.tokens?.dispose();
      request.current?.controller.abort();
    };
  }, [ready]);
  useEffect(() => {
    end.current?.scrollIntoView({ behavior: "instant", block: "end" });
  }, [messages]);

  function cancel(markInterrupted = true) {
    const current = request.current;
    if (markInterrupted) current?.tokens?.flush();
    guard.current.invalidate();
    current?.tokens?.dispose();
    request.current = undefined;
    // Cancel the server task as well as the local network stream.
    if (current?.requestId)
      void api(`/requests/${encodeURIComponent(current.requestId)}`, {
        method: "DELETE",
      }).catch(() => {});
    current?.controller.abort();
    setRunning(false);
    if (markInterrupted)
      setMessages((prev) =>
        prev.map((m, i) =>
          i === prev.length - 1 && m.role === "assistant"
            ? { ...m, interrupted: true }
            : m,
        ),
      );
  }
  function newChat() {
    cancel(false);
    setActive(undefined);
    setMessages([]);
    setError("");
    setText("");
    setSearchQuery("");
    setLoadingMessages(false);
    setNavOpen(false);
  }
  async function selectConversation(id: string) {
    cancel(false);
    const run = guard.current.start();
    setActive(id);
    setMessages([]);
    setLoadingMessages(true);
    setError("");
    setNavOpen(false);
    try {
      const result = await api<Message[]>(
        `/conversations/${encodeURIComponent(id)}/messages`,
      );
      if (guard.current.isCurrent(run))
        setMessages(
          result.map((message) => ({
            ...message,
            outputFormat:
              message.outputFormat ||
              (message.metadata?.outputFormat === "JSON" ? "JSON" : "TEXT"),
          })),
        );
    } catch (e) {
      if (guard.current.isCurrent(run)) setError(friendlyError(e));
    } finally {
      if (guard.current.isCurrent(run)) setLoadingMessages(false);
    }
  }
  async function deleteConversation(id: string) {
    if (id === activeRef.current && running) cancel();
    try {
      await api(`/conversations/${encodeURIComponent(id)}`, {
        method: "DELETE",
      });
      setConversations((prev) => prev.filter((c) => c.id !== id));
      if (id === activeRef.current) newChat();
    } catch (e) {
      setError(`Could not delete conversation: ${friendlyError(e)}`);
    }
  }
  async function submit(responseSchema?: object) {
    if (!ready || running || !text.trim() || (mode === "ONLINE" && !webAvailable)) return;
    const run = guard.current.start();
    const controller = new AbortController();
    const current: { controller: AbortController; requestId?: string; tokens?: TokenBatcher } = { controller };
    request.current = current;
    const assistantId = crypto.randomUUID(),
      now = new Date().toISOString();
    const prompt = text.trim();
    setMessages((prev) => [
      ...prev,
      {
        id: crypto.randomUUID(),
        role: "user",
        content: prompt,
        createdAt: now,
      },
      { id: assistantId, role: "assistant", content: "", createdAt: now },
    ]);
    setText("");
    setRunning(true);
    setError("");
    let complete = false;
    const update = (patch: Partial<Message>) => {
      if (guard.current.isCurrent(run))
        setMessages((prev) =>
          prev.map((m) => (m.id === assistantId ? { ...m, ...patch } : m)),
        );
    };
    const tokens = new TokenBatcher(chunk => {
      if (guard.current.isCurrent(run)) {
        setMessages(prev => prev.map(message => message.id === assistantId
          ? { ...message, content: message.content + chunk } : message));
      }
    });
    current.tokens = tokens;
    try {
      const response = await apiFetch("/ask", {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          Accept: "text/event-stream",
        },
        signal: controller.signal,
        body: JSON.stringify({
          text: prompt,
          conversationId: active,
          mode,
          ...(mode === "ONLINE" && searchQuery.trim() ? { searchQuery: searchQuery.trim().slice(0, 512) } : {}),
          responseSchema,
          recordForLearning: !user.guest && learning?.canCapture === true && learning.captureEnabled === true && recordForLearning,
          useExamples: learning?.examplesEnabled === true && useExamples,
        }),
      });
      if (!response.ok) {
        let message = `Request failed (${response.status}).`;
        try {
          const body = await response.json();
          message = body.message || body.error?.message || message;
        } catch {
          /* Preserve HTTP status. */
        }
        throw new Error(message);
      }
      if (!response.body)
        throw new Error("The server did not return a response stream.");
      if (!response.headers.get("content-type")?.includes("text/event-stream"))
        throw new Error(
          "The server returned an unsupported response format. Expected an event stream.",
        );
      await consumeEvents(response.body, (event, data) => {
        const payload = data as Record<string, unknown>;
        // A meta event may arrive after Stop was clicked but before abort settles.
        if (event === "meta" && typeof payload.requestId === "string") {
          current.requestId = payload.requestId;
          if (!guard.current.isCurrent(run)) {
            void api(`/requests/${encodeURIComponent(payload.requestId)}`, {
              method: "DELETE",
            }).catch(() => {});
            return;
          }
          // A new conversation is persisted only when result arrives. Keeping
          // the original active identity lets failed or cancelled first turns
          // retry without sending the transient UUID announced in meta.
        }
        if (!guard.current.isCurrent(run)) return;
        if (
          event === "token" &&
          !responseSchema &&
          typeof payload.text === "string"
        )
          tokens.push(payload.text);
        if (event === "result") {
          tokens.dispose();
          const result = data as Result;
          complete = true;
          setActive(result.conversationId);
          update({
            content:
              typeof result.output === "string"
                ? result.output
                : JSON.stringify(result.output, null, 2),
            outputFormat: result.outputFormat,
            metadata: result.metadata,
          });
        }
        if (event === "error")
          throw new Error(
            typeof payload.message === "string"
              ? payload.message
              : "The model could not complete this response.",
          );
      });
      if (guard.current.isCurrent(run) && !complete)
        throw new Error(
          "The response ended before completion. Please try again.",
        );
    } catch (e) {
      tokens.flush();
      if (guard.current.isCurrent(run)) {
        setError(friendlyError(e));
        update({ interrupted: true });
      }
    } finally {
      tokens.dispose();
      if (guard.current.isCurrent(run)) {
        setRunning(false);
        request.current = undefined;
        void loadHistory();
        void loadStatus();
      }
    }
  }
  const activeConversation = conversations.find((c) => c.id === active);
  const unavailable =
    !ready || !!statusError || !status?.runtime.available || !status.database.available;
  return (
    <div className="app-shell">
      <Sidebar
        open={navOpen}
        close={() => setNavOpen(false)}
        conversations={conversations}
        active={active}
        status={status}
        loading={historyLoading}
        historyError={historyError}
        onNew={newChat}
        onSelect={(id) => void selectConversation(id)}
        onDelete={(id) => void deleteConversation(id)}
        username={user.username}
        guest={user.guest === true}
        admin={user.role === "ADMIN"}
        ready={ready}
        onSignIn={() => { setNavOpen(false); signIn(); }}
        onLogout={() => void logout()}
      />
      <main
        className="main"
        inert={navOpen || !!details}
      >
        <header className="topbar">
          <button
            className="icon-button mobile-only"
            onClick={() => setNavOpen(true)}
            aria-label="Open navigation"
          >
            <Menu size={21} />
          </button>
          <div className="breadcrumb">
            Workspace
            <ChevronRight size={14} />
            <span>
              {activeConversation?.title ||
                (messages.length ? "Conversation" : "New conversation")}
            </span>
          </div>
          <div className="private-label">
            <ShieldCheck size={16} />
            <span>Local by default</span>
          </div>
        </header>
        <div className="chat-scroll">
          <div
            className={`chat-content ${messages.length ? "has-messages" : ""}`}
          >
            {!messages.length && !loadingMessages && (
              <section className="welcome">
                <div className="welcome-mark" aria-hidden="true">
                  h.
                </div>
                <h1>
                  A little clarity.
                  <br />
                  <em>A lot of possibility.</em>
                </h1>
                <p>
                  Your space to think, create, and work things through.
                  <br />
                  Start a conversation. See where it takes you.
                </p>
                <div className="suggestions">
                  {suggestions.map((s) => (
                    <button
                      key={s.title}
                      onClick={() => {
                        setText(s.text);
                        document
                          .querySelector<HTMLTextAreaElement>(".prompt-input")
                          ?.focus();
                      }}
                    >
                      <span>{s.title}</span>
                      <ArrowUpRight size={17} />
                    </button>
                  ))}
                </div>
              </section>
            )}
            {loadingMessages && (
              <p className="loading-message" role="status">
                Opening conversation…
              </p>
            )}
            {messages.length > 0 && (
              <section
                className="messages"
                aria-label="Messages"
                aria-busy={running}
              >
                {messages.map((message, index) => (
                  <MessageView
                    key={message.id}
                    message={message}
                    streaming={running && index === messages.length - 1}
                    onDetails={setDetails}
                    canReview={!user.guest && learning?.reviewEnabled === true}
                  />
                ))}
              </section>
            )}
            <div ref={end} />
          </div>
        </div>
        <div className="bottom-area">
          {unavailable && (
            <div className="runtime-callout" role="status">
              <AlertCircle size={17} />
              <div>
                <strong>
                  {statusError
                    ? "Cannot reach local services"
                    : status && !status.database.available
                      ? "Conversation storage is unavailable"
                      : status
                        ? "Your local model is not running"
                        : "Connecting to your local workspace…"}
                </strong>
                <p>
                  {statusError
                    ? "Start the backend on port 8080, then retry."
                    : status && !status.database.available
                      ? "Check the database connection in backend configuration, then retry."
                      : status
                        ? "Open Settings, choose your GGUF model, and activate the local runtime."
                        : "Checking the model and conversation storage."}
                </p>
              </div>
              <button
                disabled={!ready}
                onClick={() => void loadStatus()}
                aria-label="Retry service connection"
              >
                <RefreshCw size={15} />
                <span>Retry</span>
              </button>
            </div>
          )}
          {(learning?.canCapture && learning.captureEnabled && !user.guest || learning?.examplesEnabled) && <div className="learning-consent">
            {learning?.canCapture && learning.captureEnabled && !user.guest && <label><input id="record-for-learning" type="checkbox" checked={recordForLearning} disabled={running} onChange={(event) => setRecordForLearning(event.target.checked)} /> Save response for review</label>}
            {learning?.examplesEnabled && <label><input id="use-learning-examples" type="checkbox" checked={useExamples} disabled={running} onChange={(event) => setUseExamples(event.target.checked)} /> Use approved examples</label>}
            {recordForLearning && <p>Stores this request and response for administrator review. Sharing and export require separate approval.</p>}
          </div>}
          <Composer
            text={text}
            setText={setText}
            mode={mode}
            setMode={setMode}
            running={running}
            disabled={unavailable || loadingMessages}
            submit={(schema) => void submit(schema)}
            stop={() => cancel()}
            error={error}
            searchQuery={searchQuery}
            setSearchQuery={setSearchQuery}
            webAvailable={webAvailable}
            guestWebBlocked={user.guest === true && web?.enabled === true && !web.guestEnabled}
          />
        </div>
      </main>
      {details && <DetailsDrawer message={details} close={closeDetails} />}
    </div>
  );
}
