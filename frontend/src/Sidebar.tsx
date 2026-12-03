import { useEffect, useRef, useState } from "react";
import {
  Plus,
  Search,
  Trash2,
  X,
  MessageSquare,
  ArrowUpRight,
  Settings,
} from "lucide-react";
import type { Conversation, Status } from "./types";
import { dateLabel } from "./api";

interface Props {
  open: boolean;
  close: () => void;
  conversations: Conversation[];
  active?: string;
  status?: Status;
  loading: boolean;
  onNew: () => void;
  onSelect: (id: string) => void;
  onDelete: (id: string) => void;
  username: string;
  guest: boolean;
  admin: boolean;
  ready: boolean;
  onSignIn: () => void;
  onLogout: () => void;
  historyError?: string;
}
export default function Sidebar({
  open,
  close,
  conversations,
  active,
  status,
  loading,
  onNew,
  onSelect,
  onDelete,
  username,
  guest,
  admin,
  ready,
  onSignIn,
  onLogout,
  historyError,
}: Props) {
  const [search, setSearch] = useState("");
  const navigation = useRef<HTMLElement>(null);
  useEffect(() => {
    if (!open) return;
    const previous = document.activeElement as HTMLElement;
    navigation.current?.querySelector<HTMLButtonElement>("button")?.focus();
    return () => previous?.focus();
  }, [open]);
  const filtered = conversations.filter((c) =>
    c.title.toLowerCase().includes(search.toLowerCase()),
  );
  return (
    <>
      {open && (
        <button
          className="scrim"
          aria-label="Close navigation"
          onClick={close}
        />
      )}
      <aside
        ref={navigation}
        className={`sidebar ${open ? "is-open" : ""}`}
        aria-label="Main navigation"
        role={open ? "dialog" : undefined}
        aria-modal={open || undefined}
        onKeyDown={(event) => {
          if (!open) return;
          if (event.key === "Escape") close();
          if (event.key !== "Tab") return;
          const items =
            navigation.current?.querySelectorAll<HTMLElement>("button,input,a[href]");
          if (!items?.length) return;
          const first = items[0],
            last = items[items.length - 1];
          if (event.shiftKey && document.activeElement === first) {
            event.preventDefault();
            last.focus();
          }
          if (!event.shiftKey && document.activeElement === last) {
            event.preventDefault();
            first.focus();
          }
        }}
      >
        <div className="brand">
          <span className="brand-symbol">h.</span>
          <span>
            HMJ <b>AI</b>
          </span>
          <button
            className="icon-button mobile-only"
            onClick={close}
            aria-label="Close navigation"
          >
            <X size={20} />
          </button>
        </div>
        <button className="new-chat" onClick={onNew}>
          <Plus size={18} />
          New conversation
          <ArrowUpRight className="new-chat-arrow" size={16} />
        </button>
        <label className="history-search">
          <Search size={16} />
          <input
            aria-label="Search conversations"
            placeholder="Search conversations"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
          />
        </label>
        <div className="history-heading">
          YOUR CONVERSATIONS <span>{conversations.length}</span>
        </div>
        <nav className="conversation-list" aria-label="Conversation history">
          {loading ? (
            <p className="sidebar-empty">Loading conversations…</p>
          ) : historyError ? (
            <p className="sidebar-empty error-light">{historyError}</p>
          ) : filtered.length ? (
            filtered.map((c) => (
              <div
                className={`history-row ${active === c.id ? "active" : ""}`}
                key={c.id}
              >
                <button
                  className="conversation-button"
                  onClick={() => onSelect(c.id)}
                  title={`${c.title} · ${dateLabel(c.updatedAt)}`}
                >
                  <MessageSquare size={15} />
                  <span>{c.title || "Untitled conversation"}</span>
                </button>
                <button
                  className="delete-button"
                  aria-label={`Delete ${c.title || "conversation"}`}
                  onClick={() => onDelete(c.id)}
                >
                  <Trash2 size={14} />
                </button>
              </div>
            ))
          ) : (
            <p className="sidebar-empty">
              {search
                ? "No matching conversations."
                : "A clear space for your next idea. Your conversations will appear here."}
            </p>
          )}
        </nav>
        <div className="sidebar-bottom">
          {admin && <a className="knowledge-button" href="/admin">
            <Settings size={18} />
            <span>Administration</span>
            <ArrowUpRight size={15} />
          </a>}
          <div className="system-status">
            <span
              className={`status-dot ${status?.runtime.available ? "ready" : ""}`}
            />
            <div>
              <strong>
                {status
                  ? status.runtime.available
                    ? "Local model connected"
                    : "Local model unavailable"
                  : "Checking local services"}
              </strong>
              <span>
                {status
                  ? status.database.available
                    ? "Conversation storage connected"
                    : "Conversation storage unavailable"
                  : "Connecting to your workspace"}
              </span>
            </div>
          </div>
          <div className="sidebar-account"><span title={guest ? "Guest session" : username}>{guest ? "Guest session" : username}</span><button disabled={!ready} onClick={guest ? onSignIn : onLogout}>{guest ? "Sign in" : "Sign out"}</button></div>
          {guest && <p className="sidebar-note">Guest history is available only during this session. Signing out or restarting the server ends access.</p>}
        </div>
      </aside>
    </>
  );
}
