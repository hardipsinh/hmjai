import { useEffect, useState } from "react";
import { api, apiFetch, dateLabel, friendlyError } from "./api";
import type { LearningConfig } from "./types";

interface LearningCase {
  id: string; ownerId?: string; requestId?: string; conversationId?: string;
  outputFormat?: "TEXT" | "JSON"; modelVersion?: string; promptVersion?: string;
  createdAt?: string; snapshot?: unknown; output?: unknown; outputSchema?: unknown;
}
interface Review {
  id: string; caseId: string; ownerId?: string; kind: string; status: string;
  revision: number; output: unknown; comment?: string; shareable: boolean;
  exportable: boolean; scenarioGroup?: string; createdAt?: string;
}
interface Dataset { id: string; name: string; status: string; manifest?: unknown; members?: unknown[]; error?: string; createdAt?: string }
interface Job { id: string; type: string; status: string; datasetId?: string; attempts?: number; error?: string; createdAt?: string; updatedAt?: string }
type TrainingOperation = "TRAIN" | "CONVERT" | "EVALUATE";
interface TrainingReadiness { enabled: boolean; ready: boolean; reasons: string[]; operations: TrainingOperation[] }
interface TrainingRelease { id: string; status: string; datasetId?: string; createdAt?: string }
const flags: { key: keyof LearningConfig; label: string; help: string }[] = [
  { key: "reviewEnabled", label: "Review feedback", help: "Allow owners to submit feedback and administrators to review it." },
  { key: "captureEnabled", label: "Capture opted-in responses", help: "Offer signed-in users a choice to save each request and response for review. Off by default." },
  { key: "examplesEnabled", label: "Approved examples", help: "Offer a separate opt-in to use administrator-approved, shareable examples in requests." },
  { key: "exportEnabled", label: "Dataset exports", help: "Allow export jobs using approved examples with explicit export permission." },
  { key: "trainingEnabled", label: "Optional training", help: "Enable the training workflow independently. A compatible trainer and hardware must still be verified." },
];
const jsonRequest = (method: string, value: unknown): RequestInit => ({ method, headers: { "Content-Type": "application/json" }, body: JSON.stringify(value) });
const display = (value: unknown) => typeof value === "string" ? value : JSON.stringify(value ?? null, null, 2);

export default function Learning() {
  const [config, setConfig] = useState<LearningConfig>();
  const [draft, setDraft] = useState<LearningConfig>();
  const [cases, setCases] = useState<LearningCase[]>([]);
  const [reviews, setReviews] = useState<Review[]>([]);
  const [datasets, setDatasets] = useState<Dataset[]>([]);
  const [jobs, setJobs] = useState<Job[]>([]);
  const [selected, setSelected] = useState<Review>();
  const [caseDetail, setCaseDetail] = useState<LearningCase>();
  const [detailBusy, setDetailBusy] = useState(false);
  const [shareable, setShareable] = useState(false);
  const [exportable, setExportable] = useState(false);
  const [scenarioGroup, setScenarioGroup] = useState("");
  const [datasetName, setDatasetName] = useState("");
  const [datasetDetail, setDatasetDetail] = useState<Dataset>();
  const [jobDetail, setJobDetail] = useState<Job>();
  const [busy, setBusy] = useState(false);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [readiness, setReadiness] = useState<TrainingReadiness>();
  const [trainingError, setTrainingError] = useState("");
  const [releases, setReleases] = useState<TrainingRelease[]>([]);
  const [trainingOperation, setTrainingOperation] = useState<TrainingOperation>("TRAIN");
  const [trainingDataset, setTrainingDataset] = useState("");
  const [trainingParent, setTrainingParent] = useState("");
  const completeDatasets = datasets.filter(dataset => dataset.status === "COMPLETE");
  const parentType = trainingOperation === "CONVERT" ? "TRAIN" : "CONVERT";
  const parents = jobs.filter(job => job.datasetId === trainingDataset && job.type === parentType && job.status === "COMPLETE");
  const canQueueTraining = config?.trainingEnabled === true && readiness?.enabled === true && readiness.ready === true
    && readiness.operations.includes(trainingOperation) && completeDatasets.some(dataset => dataset.id === trainingDataset)
    && (trainingOperation === "TRAIN" || parents.some(job => job.id === trainingParent));

  async function refreshTraining(signal?: AbortSignal) {
    const [environment, candidates] = await Promise.allSettled([
      api<TrainingReadiness>("/admin/learning/training/readiness", { signal }),
      api<TrainingRelease[]>("/admin/learning/training/releases", { signal }),
    ]);
    if (signal?.aborted) return;
    if (environment.status === "fulfilled" && Array.isArray(environment.value.reasons) && Array.isArray(environment.value.operations)) {
      setReadiness(environment.value); setTrainingError("");
    } else { setReadiness(undefined); setTrainingError("Optional training readiness is unavailable. Review and dataset export remain available."); }
    setReleases(candidates.status === "fulfilled" && Array.isArray(candidates.value) ? candidates.value : []);
  }

  async function refresh(signal?: AbortSignal) {
    setLoading(true); setError("");
    try {
      const [settings, captured, feedback, exports, tasks] = await Promise.all([
        api<LearningConfig>("/admin/learning/config", { signal }),
        api<LearningCase[]>("/admin/learning/cases", { signal }),
        api<Review[]>("/admin/learning/reviews", { signal }),
        api<Dataset[]>("/admin/learning/datasets", { signal }),
        api<Job[]>("/admin/learning/jobs", { signal }),
      ]);
      if (signal?.aborted) return;
      setConfig(settings); setDraft(settings); setCases(captured); setReviews(feedback); setDatasets(exports); setJobs(tasks);
    } catch (failure) { if (!signal?.aborted) setError(friendlyError(failure)); }
    finally { if (!signal?.aborted) setLoading(false); }
  }
  useEffect(() => { const controller = new AbortController(); void refresh(controller.signal); void refreshTraining(controller.signal); return () => controller.abort(); }, []);
  useEffect(() => {
    if (!selected) { setCaseDetail(undefined); return; }
    const controller = new AbortController(); setCaseDetail(undefined); setDetailBusy(true);
    void api<LearningCase>(`/admin/learning/cases/${encodeURIComponent(selected.caseId)}`, { signal: controller.signal })
      .then(setCaseDetail).catch((failure) => { if (!controller.signal.aborted) setError(friendlyError(failure)); })
      .finally(() => { if (!controller.signal.aborted) setDetailBusy(false); });
    return () => controller.abort();
  }, [selected?.caseId]);

  async function saveConfig() {
    if (!draft || busy) return; setBusy(true); setError(""); setNotice("");
    try { const saved = await api<LearningConfig>("/admin/learning/config", jsonRequest("PUT", draft)); setConfig(saved); setDraft(saved); setNotice("Learning configuration saved. Each feature is controlled independently."); void refreshTraining(); }
    catch (failure) { setError(friendlyError(failure)); } finally { setBusy(false); }
  }
  function chooseReview(review: Review) {
    setSelected(review); setShareable(review.shareable === true); setExportable(review.exportable === true); setScenarioGroup(review.scenarioGroup || ""); setError(""); setNotice("");
  }
  async function decide(status: "APPROVED" | "REJECTED" | "ARCHIVED") {
    if (!selected || busy || !config?.reviewEnabled || !caseDetail) return;
    setBusy(true); setError(""); setNotice("");
    try {
      const saved = await api<Review>(`/admin/learning/reviews/${encodeURIComponent(selected.id)}`, jsonRequest("PUT", { status, shareable, exportable, scenarioGroup, expectedRevision: selected.revision }));
      setReviews(previous => previous.map(review => review.id === saved.id ? saved : review)); setSelected(saved);
      setNotice(`Review ${status.toLowerCase()}. The original response is preserved.`);
    } catch (failure) { setError(`${friendlyError(failure)} Refresh the queue before retrying if this review has changed.`); }
    finally { setBusy(false); }
  }
  async function createDataset() {
    if (!datasetName.trim() || busy || !config?.exportEnabled) return;
    setBusy(true); setError(""); setNotice("");
    try {
      const queued = await api<{ datasetId: string; jobId: string }>("/admin/learning/datasets", jsonRequest("POST", { name: datasetName.trim() }));
      setNotice(`Dataset export queued. Dataset ${queued.datasetId}; job ${queued.jobId}. Refresh jobs to check completion.`); setDatasetName("");
      await refresh();
    } catch (failure) { setError(friendlyError(failure)); } finally { setBusy(false); }
  }
  async function inspectDataset(id: string) { setError(""); try { setDatasetDetail(await api<Dataset>(`/admin/learning/datasets/${encodeURIComponent(id)}`)); } catch (failure) { setError(friendlyError(failure)); } }
  async function queueTraining() {
    if (!canQueueTraining || busy) return;
    setBusy(true); setError(""); setNotice("");
    try {
      const queued = await api<{ jobId: string }>("/admin/learning/training/jobs", jsonRequest("POST", { type: trainingOperation, datasetId: trainingDataset, ...(trainingOperation !== "TRAIN" ? { parentJobId: trainingParent } : {}) }));
      setNotice(`Training job queued: ${queued.jobId}. This does not activate a model. Refresh jobs to check completion.`);
      await refresh(); void refreshTraining();
    } catch (failure) { setError(friendlyError(failure)); } finally { setBusy(false); }
  }
  async function inspectJob(id: string) { setError(""); try { setJobDetail(await api<Job>(`/admin/learning/jobs/${encodeURIComponent(id)}`)); } catch (failure) { setError(friendlyError(failure)); } }
  async function download(dataset: Dataset) {
    setError(""); setBusy(true);
    try {
      const response = await apiFetch(`/admin/learning/datasets/${encodeURIComponent(dataset.id)}/download`);
      const url = URL.createObjectURL(await response.blob()); const link = document.createElement("a");
      link.href = url; link.download = `learning-${dataset.id}.zip`; document.body.append(link); link.click(); link.remove(); setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (failure) { setError(friendlyError(failure)); } finally { setBusy(false); }
  }
  return <div className="learning-page" aria-label="Learning administration">
    <section className="console-panel"><div className="console-section-heading"><h2>Learning</h2><button className="secondary-button" disabled={loading || busy} onClick={() => { setSelected(undefined); void refresh(); void refreshTraining(); }}>Refresh learning</button></div>
      <p className="field-help">Review captured responses, approve examples, and prepare versioned datasets. Private chat history is captured only when a user opts in. Feedback and exports do not update model weights.</p>
      {loading && <p role="status">Loading learning workspace…</p>}
      {error && <p className="error-text" role="alert">{error}</p>}
      {notice && <p className="admin-notice" role="status">{notice}</p>}
      {!config && !loading && <p className="field-help">The learning service is unavailable. Retry when the backend supports learning administration.</p>}
      {draft && <><h3>Feature configuration</h3><div className="learning-flags">{flags.map(flag => <label key={flag.key}><input id={`learning-${flag.key}`} type="checkbox" checked={draft[flag.key]} disabled={busy} onChange={event => setDraft({ ...draft, [flag.key]: event.target.checked })} /><span><strong>{flag.label}</strong><small>{flag.help}</small></span></label>)}</div><button className="primary-button" disabled={busy} onClick={() => void saveConfig()}>Save learning configuration</button></>}
    </section>
    <section className="console-panel"><h2>Review queue</h2><p className="field-help">Latest {reviews.length} feedback items and {cases.length} captured responses (up to 100 each). Review the request, original response, and correction before deciding. Sharing and export permissions start off.</p>
      {config && !config.reviewEnabled && <p className="learning-disabled" role="status">Review is disabled. Enable review feedback to make decisions.</p>}
      <div className="learning-review-grid"><div className="learning-review-list">{reviews.length ? reviews.map(review => <button className={`learning-review-item ${selected?.id === review.id ? "selected" : ""}`} key={review.id} aria-pressed={selected?.id === review.id} onClick={() => chooseReview(review)}><strong>{review.kind === "CORRECT" ? "Review correction" : "Review acceptance"}</strong><span>{review.status} · Revision {review.revision}</span><small>{dateLabel(review.createdAt)} · {review.caseId}</small></button>) : <p className="field-help">No feedback has been submitted.</p>}</div>
        {selected ? <div className="learning-review-detail"><h3>{selected.kind === "CORRECT" ? "Correction" : "Acceptance"} · {selected.status}</h3>
          {detailBusy && <p role="status">Loading original response…</p>}
          {caseDetail && <><h4>Captured request</h4><pre>{display(caseDetail.snapshot)}</pre><h4>Original response</h4><pre>{display(caseDetail.output)}</pre>{caseDetail.outputSchema != null && <details><summary>Response schema</summary><pre>{display(caseDetail.outputSchema)}</pre></details>}<p className="field-help">{caseDetail.outputFormat} · Model {caseDetail.modelVersion || "unavailable"} · Prompt {caseDetail.promptVersion || "unavailable"}</p></>}
          <h4>{selected.kind === "CORRECT" ? "Proposed corrected response" : "Accepted response"}</h4><pre>{display(selected.output)}</pre>{selected.comment && <p className="field-help">Owner comment: {selected.comment}</p>}
          <label className="learning-check"><input id="review-shareable" type="checkbox" checked={shareable} disabled={busy || !config?.reviewEnabled} onChange={event => setShareable(event.target.checked)} /> Allow as a shared approved example</label>
          <label className="learning-check"><input id="review-exportable" type="checkbox" checked={exportable} disabled={busy || !config?.reviewEnabled} onChange={event => setExportable(event.target.checked)} /> Allow inclusion in dataset exports</label>
          <label className="learning-field" htmlFor="review-scenario">Scenario group<input id="review-scenario" value={scenarioGroup} disabled={busy || !config?.reviewEnabled} onChange={event => setScenarioGroup(event.target.value)} placeholder="Group related examples to prevent split leakage" /></label>
          <div className="learning-actions"><button className="primary-button" disabled={busy || !config?.reviewEnabled || !caseDetail} onClick={() => void decide("APPROVED")}>Approve review</button><button className="secondary-button" disabled={busy || !config?.reviewEnabled || !caseDetail} onClick={() => void decide("REJECTED")}>Reject review</button><button className="secondary-button" disabled={busy || !config?.reviewEnabled || !caseDetail} onClick={() => void decide("ARCHIVED")}>Archive review</button></div>
        </div> : <p className="field-help">Select feedback to compare the captured response and proposed correction.</p>}
      </div>
    </section>
    <section className="console-panel"><h2>Dataset exports</h2><p className="field-help">Exports include only approved, exportable review revisions. Dataset membership and provenance remain attached to the export.</p>
      {config && !config.exportEnabled && <p className="learning-disabled" role="status">Dataset export is disabled.</p>}
      <form className="learning-dataset-form" onSubmit={event => { event.preventDefault(); void createDataset(); }}><label className="learning-field" htmlFor="dataset-name">Dataset name<input id="dataset-name" value={datasetName} maxLength={200} required disabled={busy || !config?.exportEnabled} onChange={event => setDatasetName(event.target.value)} /></label><button className="primary-button" disabled={busy || !config?.exportEnabled || !datasetName.trim()}>Create dataset export</button></form>
      {datasets.length ? <div className="user-table"><table><thead><tr><th>Name</th><th>Status</th><th>Created</th><th>Actions</th></tr></thead><tbody>{datasets.map(dataset => <tr key={dataset.id}><td>{dataset.name}</td><td>{dataset.status}{dataset.error && <p className="error-text">{dataset.error}</p>}</td><td>{dateLabel(dataset.createdAt)}</td><td><div className="learning-actions"><button className="secondary-button" onClick={() => void inspectDataset(dataset.id)}>Inspect dataset</button><button className="secondary-button" disabled={busy || !config?.exportEnabled || dataset.status !== "COMPLETE"} onClick={() => void download(dataset)}>Download archive</button></div></td></tr>)}</tbody></table></div> : <p className="field-help">No datasets have been created.</p>}
      {datasetDetail && <details open><summary>Dataset {datasetDetail.name}: manifest and membership</summary><pre className="diagnostic-output">{display(datasetDetail)}</pre></details>}
    </section>
    <section className="console-panel"><h2>Jobs and training readiness</h2><p className="field-help">Export preparation runs as a background job. Refresh to check its current status.</p>
      <p className="learning-disabled">{config?.trainingEnabled ? "Training is enabled in configuration. A compatible training runtime and hardware must be verified before any training can start." : "Training is disabled. Dataset preparation and review can be used independently."}</p>
      {trainingError && <p className="field-help" role="status">{trainingError}</p>}
      {readiness && <div><p className="field-help" role="status">{readiness.ready && readiness.enabled && config?.trainingEnabled ? "The configured training environment passed its readiness check." : "The training environment is not ready to accept jobs."}</p>{readiness.reasons.length > 0 && <ul className="field-help">{readiness.reasons.map((reason, index) => <li key={index}>{reason}</li>)}</ul>}</div>}
      <form className="learning-training-form" onSubmit={event => { event.preventDefault(); void queueTraining(); }}>
        <label className="learning-field" htmlFor="training-operation">Operation<select id="training-operation" value={trainingOperation} disabled={busy || !config?.trainingEnabled || !readiness?.ready} onChange={event => { setTrainingOperation(event.target.value as TrainingOperation); setTrainingParent(""); }}><option value="TRAIN">Train adapter</option><option value="CONVERT">Convert candidate</option><option value="EVALUATE">Evaluate candidate</option></select></label>
        <label className="learning-field" htmlFor="training-dataset">Complete dataset<select id="training-dataset" value={trainingDataset} disabled={busy || !config?.trainingEnabled || !readiness?.ready} onChange={event => { setTrainingDataset(event.target.value); setTrainingParent(""); }}><option value="">Choose a complete dataset</option>{completeDatasets.map(dataset => <option key={dataset.id} value={dataset.id}>{dataset.name}</option>)}</select></label>
        {trainingOperation !== "TRAIN" && <label className="learning-field" htmlFor="training-parent">Completed {parentType.toLowerCase()} job<select id="training-parent" value={trainingParent} disabled={busy || !config?.trainingEnabled || !readiness?.ready} onChange={event => setTrainingParent(event.target.value)}><option value="">Choose a completed parent job</option>{parents.map(job => <option key={job.id} value={job.id}>{job.id}</option>)}</select></label>}
        <button className="primary-button" disabled={busy || !canQueueTraining}>Queue training job</button>
      </form>
      <p className="field-help">Training, conversion, and evaluation are separate jobs. Candidates are not activated automatically and are not verified for normal use until evaluated.</p>
      {releases.length > 0 && <div className="user-table"><table><caption>Candidate releases</caption><thead><tr><th>Release</th><th>Status</th><th>Dataset</th><th>Created</th></tr></thead><tbody>{releases.map(release => <tr key={release.id}><td>{release.id}</td><td>{release.status}</td><td>{release.datasetId || "Unavailable"}</td><td>{dateLabel(release.createdAt)}</td></tr>)}</tbody></table></div>}
      {jobs.length ? <div className="user-table"><table><thead><tr><th>Job</th><th>Status</th><th>Attempts</th><th>Updated</th><th>Details</th></tr></thead><tbody>{jobs.map(job => <tr key={job.id}><td>{job.type}</td><td>{job.status}{job.error && <p className="error-text">{job.error}</p>}</td><td>{job.attempts ?? 0}</td><td>{dateLabel(job.updatedAt)}</td><td><button className="secondary-button" onClick={() => void inspectJob(job.id)}>Inspect job</button></td></tr>)}</tbody></table></div> : <p className="field-help">No learning jobs.</p>}
      {jobDetail && <pre className="diagnostic-output" aria-label="Learning job detail">{display(jobDetail)}</pre>}
    </section>
  </div>;
}
