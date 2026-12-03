import { useState } from "react";
import {
  ArrowUp,
  SlidersHorizontal,
  Square,
  WifiOff,
  Globe2,
  ChevronDown,
} from "lucide-react";
import type { Mode } from "./types";

interface Props {
  text: string;
  setText: (text: string) => void;
  mode: Mode;
  setMode: (mode: Mode) => void;
  running: boolean;
  disabled: boolean;
  submit: (schema?: object) => void;
  stop: () => void;
  error?: string;
  searchQuery: string;
  setSearchQuery: (query: string) => void;
  webAvailable: boolean;
  guestWebBlocked?: boolean;
}
export default function Composer({
  text,
  setText,
  mode,
  setMode,
  running,
  disabled,
  submit,
  stop,
  error,
  searchQuery,
  setSearchQuery,
  webAvailable,
  guestWebBlocked,
}: Props) {
  const [advanced, setAdvanced] = useState(false);
  const [schema, setSchema] = useState("");
  const [schemaError, setSchemaError] = useState("");
  function send() {
    if (running || !text.trim() || disabled || (mode === "ONLINE" && !webAvailable)) return;
    let parsed: object | undefined;
    if (schema.trim()) {
      try {
        parsed = JSON.parse(schema);
        if (!parsed || Array.isArray(parsed) || typeof parsed !== "object")
          throw new Error();
      } catch {
        setSchemaError("Enter a valid JSON schema object.");
        setAdvanced(true);
        return;
      }
    }
    setSchemaError("");
    submit(parsed);
  }
  return (
    <div className="composer-area">
      <form
        className="composer"
        onSubmit={(e) => {
          e.preventDefault();
          send();
        }}
      >
        {mode === "ONLINE" && <div className="advanced-options web-search-options">
          <label htmlFor="web-search-query">Search terms <span>Optional · up to 512 characters</span></label>
          <input id="web-search-query" value={searchQuery} maxLength={512} disabled={running} onChange={(event) => setSearchQuery(event.target.value)} placeholder="Leave empty to search using this message" />
          <p>Search terms leave this computer for public search providers. Conversation history is never sent. Leave empty to send your current message as the search terms.</p>
          {!webAvailable && <p role="status">{guestWebBlocked ? "Guest web search is disabled. Sign in to use web search." : "Web search is disabled or unavailable. An administrator can enable it in Web Sources."}</p>}
        </div>}
        {advanced && (
          <div className="advanced-options">
            <label htmlFor="response-schema">
              Response JSON schema <span>Optional</span>
            </label>
            <textarea
              id="response-schema"
              value={schema}
              onChange={(e) => setSchema(e.target.value)}
              placeholder={
                '{"type":"object","properties":{"summary":{"type":"string"}},"required":["summary"]}'
              }
              rows={3}
            />
            <p>
              Leave empty for a natural language response. Structured output is
              shown after validation.
            </p>
            {schemaError && (
              <p className="error-text" role="alert">
                {schemaError}
              </p>
            )}
          </div>
        )}
        <textarea
          aria-label="Message HMJ AI"
          className="prompt-input"
          value={text}
          rows={2}
          placeholder="Ask a question, explore an idea, get something done…"
          onChange={(e) => setText(e.target.value)}
          onKeyDown={(e) => {
            if (
              e.key === "Enter" &&
              !e.shiftKey &&
              !e.nativeEvent.isComposing
            ) {
              e.preventDefault();
              send();
            }
          }}
        />
        <div className="composer-tools">
          <label className="mode-select">
            {mode === "OFFLINE" ? <WifiOff size={15} /> : <Globe2 size={15} />}
            <select
              aria-label="Connection mode"
              value={mode}
              onChange={(e) => setMode(e.target.value as Mode)}
              disabled={running}
            >
              <option value="OFFLINE">Offline</option>
              <option value="ONLINE_ASSISTED">Online-assisted</option>
              <option value="ONLINE">Online — search web</option>
            </select>
            <ChevronDown size={13} />
          </label>
          <button
            className={`icon-button settings-button ${advanced ? "selected" : ""}`}
            type="button"
            aria-expanded={advanced}
            aria-label="Response format settings"
            onClick={() => setAdvanced((v) => !v)}
          >
            <SlidersHorizontal size={17} />
          </button>
          <span className="composer-spacer" />
          <span className="keyboard-hint">Enter to send</span>
          {running ? (
            <button
              type="button"
              className="send-button stop-button"
              onClick={stop}
              aria-label="Stop response"
            >
              <Square size={16} fill="currentColor" />
            </button>
          ) : (
            <button
              type="submit"
              className="send-button"
              disabled={!text.trim() || disabled || (mode === "ONLINE" && !webAvailable)}
              aria-label="Send message"
            >
              <ArrowUp size={21} />
            </button>
          )}
        </div>
      </form>
      {error && (
        <p className="composer-error" role="alert">
          {error}
        </p>
      )}
      <p className="composer-note">
        {mode === "OFFLINE"
          ? "Offline mode keeps inference local. No internet access is used."
          : mode === "ONLINE"
            ? "Online mode searches public websites. Responses are generated by your local model."
            : "Online-assisted mode uses configured sources. Responses are generated locally."}
        <span>AI can make mistakes. Review important information.</span>
      </p>
    </div>
  );
}
