import Markdown from "react-markdown";
import { memo, useState } from "react";
import { ArrowUpRight, Info, Square } from "lucide-react";
import { api, dateLabel, friendlyError, safeUrl } from "./api";
import type { Message } from "./types";

function MessageView({
  message,
  streaming,
  onDetails,
  canReview = false,
}: {
  message: Message;
  streaming: boolean;
  onDetails: (message: Message) => void;
  canReview?: boolean;
}) {
  const isUser = message.role === "user";
  const [correcting, setCorrecting] = useState(false);
  const [correction, setCorrection] = useState(message.content);
  const [comment, setComment] = useState("");
  const [feedbackPending, setFeedbackPending] = useState(false);
  const [feedbackBusy, setFeedbackBusy] = useState(false);
  const [feedbackError, setFeedbackError] = useState("");
  async function feedback(kind: "ACCEPT" | "CORRECT") {
    if (feedbackBusy || !message.metadata?.learningCaseId) return;
    setFeedbackError("");
    let correctedOutput: unknown;
    if (kind === "CORRECT") {
      if (!correction.trim()) { setFeedbackError("Enter a corrected response."); return; }
      try { correctedOutput = message.outputFormat === "JSON" ? JSON.parse(correction) : correction; }
      catch { setFeedbackError("Enter valid JSON before submitting the correction."); return; }
    }
    setFeedbackBusy(true);
    try {
      await api("/learning/feedback", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ caseId: message.metadata.learningCaseId, kind, correctedOutput, comment }) });
      setFeedbackPending(true); setCorrecting(false);
    } catch (failure) { setFeedbackError(friendlyError(failure)); }
    finally { setFeedbackBusy(false); }
  }
  return (
    <article
      className={`message ${isUser ? "user-message" : "assistant-message"}`}
    >
      <div
        className={`avatar ${isUser ? "user-avatar" : ""}`}
        aria-hidden="true"
      >
        {isUser ? "Y" : "h."}
      </div>
      <div className="message-body">
        <div className="message-label">
          <strong>{isUser ? "You" : "HMJ AI"}</strong>
          {message.createdAt && (
            <time dateTime={message.createdAt}>
              {dateLabel(message.createdAt)}
            </time>
          )}
        </div>
        <div className="message-content">
          {message.outputFormat === "JSON" ? (
            <pre className="json-result">
              <code>{message.content}</code>
            </pre>
          ) : isUser ? (
            <p className="user-content">{message.content}</p>
          ) : message.content ? (
            <Markdown
              components={{
                a: ({ href, children }) => (
                  <a
                    href={href && safeUrl(href)}
                    target="_blank"
                    rel="noopener noreferrer"
                  >
                    {children}
                  </a>
                ),
                img: ({ alt }) => <span>{alt || "[Image omitted]"}</span>,
              }}
            >
              {message.content}
            </Markdown>
          ) : streaming ? (
            <span className="thinking">
              Thinking
              <span />
              <span />
              <span />
            </span>
          ) : null}
        </div>
        {message.interrupted && (
          <p className="interrupted">
            <Square size={11} />
            Response stopped. This answer may be incomplete.
          </p>
        )}
        {!isUser && (message.metadata?.searchOutcome || message.metadata?.evidenceStatus) && <div className="web-evidence" aria-label="Web evidence status">
          {message.metadata.searchOutcome && <p>Search outcome: {message.metadata.searchOutcome.replaceAll("_", " ")}</p>}
          {message.metadata.evidenceStatus && <p>Evidence status: {message.metadata.evidenceStatus.startsWith("PENDING")
            ? "Source-backed, unreviewed" : message.metadata.evidenceStatus === "APPROVED"
              ? "Source-backed, administrator approved" : "Insufficient evidence / possibly incorrect"}</p>}
          <p>Sources provide context and may be incomplete or inaccurate. Review the original pages.</p>
        </div>}
        {message.metadata?.sources?.length ? (
          <div className="source-list">
            <div className="source-heading">Sources</div>
            {message.metadata.sources.map((source, index) => (
              <a
                key={source.id || index}
                href={safeUrl(source.url)}
                target="_blank"
                rel="noopener noreferrer"
              >
                <span className="source-index">{index + 1}</span>
                <span>
                  <strong>{source.title || source.url}</strong>
                  <small>Retrieved {dateLabel(source.retrievedAt)}</small>
                  {source.status && <small>Review status: {source.status}</small>}
                  {source.revisionId && <small>Revision: {source.revisionId}{source.version !== undefined ? ` · version ${source.version}` : ""}</small>}
                </span>
                <ArrowUpRight size={15} />
              </a>
            ))}
          </div>
        ) : null}
        {!isUser && canReview && message.metadata?.learningCaseId && !streaming && !message.interrupted && <div className="response-feedback">
          {feedbackPending ? <p role="status">Pending administrator review. Feedback does not change the model immediately.</p> : <>
            <p>Submit feedback for administrator review. Sharing and export require separate approval.</p>
            <div className="learning-actions"><button className="secondary-button" disabled={feedbackBusy} onClick={() => void feedback("ACCEPT")}>Accept</button><button className="secondary-button" disabled={feedbackBusy} onClick={() => { setCorrection(message.content); setCorrecting(true); }}>Correct</button></div>
            {correcting && <div className="correction-form"><label>Corrected response<textarea aria-label="Corrected response" value={correction} onChange={(event) => setCorrection(event.target.value)} /></label><label>Comment (optional)<textarea aria-label="Feedback comment" value={comment} onChange={(event) => setComment(event.target.value)} /></label><div className="learning-actions"><button className="primary-button" disabled={feedbackBusy} onClick={() => void feedback("CORRECT")}>{feedbackBusy ? "Submitting…" : "Submit correction"}</button><button className="secondary-button" disabled={feedbackBusy} onClick={() => setCorrecting(false)}>Cancel correction</button></div></div>}
          </>}
          {feedbackError && <p className="error-text" role="alert">{feedbackError}</p>}
        </div>}
        {message.metadata && (
          <button className="details-link" onClick={() => onDetails(message)}>
            <Info size={13} />
            Response details
            {typeof message.metadata.durationMs === "number" && (
              <span>· {(message.metadata.durationMs / 1000).toFixed(1)}s</span>
            )}
          </button>
        )}
      </div>
    </article>
  );
}

export default memo(MessageView);
