// @vitest-environment jsdom
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import Learning from "./Learning";

let host: HTMLDivElement, root: Root;
let config = { reviewEnabled: true, captureEnabled: false, examplesEnabled: false, exportEnabled: true, trainingEnabled: false };
let writes: { url: string; body: Record<string, unknown> }[];
let trainingAvailable = false;
let trainingReady = false;
beforeEach(() => {
  (globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;
  writes = [];
  vi.stubGlobal("fetch", vi.fn(async (url: string, options?: RequestInit) => {
    if (url.endsWith('/csrf')) return Response.json({ token: 'csrf', headerName: 'X-CSRF-TOKEN' });
    if (options?.body) writes.push({ url, body: JSON.parse(options.body as string) });
    if (url.endsWith('/learning/config')) return Response.json(config);
    if (url.endsWith('/training/readiness')) return trainingAvailable ? Response.json({ enabled: true, ready: trainingReady, reasons: trainingReady ? [] : ['Training executable is not configured.'], operations: ['TRAIN', 'CONVERT', 'EVALUATE'] }) : Response.json({ message: 'Not installed' }, { status: 404 });
    if (url.endsWith('/training/releases')) return Response.json([]);
    if (url.endsWith('/training/jobs')) return Response.json({ jobId: 'training-job' }, { status: 202 });
    if (url.endsWith('/learning/reviews/review')) return Response.json({ id: 'review', caseId: 'case', kind: 'CORRECT', status: 'APPROVED', revision: 2, output: 'Corrected answer', shareable: false, exportable: false, scenarioGroup: '' });
    if (url.endsWith('/learning/reviews')) return Response.json([{ id: 'review', caseId: 'case', kind: 'CORRECT', status: 'PENDING', revision: 1, output: 'Corrected answer', shareable: false, exportable: false, scenarioGroup: '' }]);
    if (url.endsWith('/learning/cases/case')) return Response.json({ id: 'case', output: 'Original answer', snapshot: { text: 'Question' }, schema: null, reviews: [] });
    if (url.endsWith('/learning/cases')) return Response.json([{ id: 'case', outputFormat: 'TEXT', createdAt: '2026-11-05T10:00:00Z' }]);
    if (url.endsWith('/learning/datasets') && options?.method === 'POST') return Response.json({ datasetId: 'dataset', jobId: 'job' }, { status: 202 });
    if (url.endsWith('/learning/datasets')) return Response.json(trainingAvailable ? [{ id: 'dataset', name: 'Approved set', status: 'COMPLETE' }] : []);
    if (url.endsWith('/learning/jobs')) return Response.json(trainingAvailable ? [{ id: 'trained-parent', type: 'TRAIN', status: 'COMPLETE', datasetId: 'dataset' }] : []);
    return Response.json({ items: [], nextCursor: null });
  }));
  host = document.createElement('div'); document.body.append(host); root = createRoot(host);
});
afterEach(async () => { await act(async () => root.unmount()); host.remove(); vi.unstubAllGlobals(); config = { reviewEnabled: true, captureEnabled: false, examplesEnabled: false, exportEnabled: true, trainingEnabled: false }; trainingAvailable = false; trainingReady = false; });
function button(label: string) { const found = [...host.querySelectorAll('button')].find(node => node.textContent?.trim() === label); if (!found) throw new Error(`Missing button ${label}`); return found; }
async function openLearning() { await act(async () => root.render(<Learning />)); }
it('reviews original and corrected answers before approving without implicit sharing or export', async () => {
  await openLearning();
  await act(async () => host.querySelector<HTMLButtonElement>('.learning-review-item')!.click());
  expect(host.textContent).toContain('Original answer'); expect(host.textContent).toContain('Corrected answer');
  expect(host.querySelector<HTMLInputElement>('#review-shareable')?.checked).toBe(false);
  expect(host.querySelector<HTMLInputElement>('#review-exportable')?.checked).toBe(false);
  await act(async () => button('Approve review').click());
  expect(writes.find(write => write.url.endsWith('/reviews/review'))?.body).toMatchObject({ status: 'APPROVED', shareable: false, exportable: false, expectedRevision: 1 });
});
it('queues a named dataset and displays disabled capture and training states honestly', async () => {
  await openLearning();
  expect(host.querySelector<HTMLInputElement>('#learning-captureEnabled')?.checked).toBe(false);
  expect(host.textContent).toContain('Training is disabled');
  const input = host.querySelector<HTMLInputElement>('#dataset-name')!;
  await act(async () => { Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!.call(input, 'Reviewed examples'); input.dispatchEvent(new Event('input', { bubbles: true })); });
  await act(async () => button('Create dataset export').click());
  expect(writes.find(write => write.url.endsWith('/datasets'))?.body).toEqual({ name: 'Reviewed examples' });
  expect(host.textContent).toContain('Dataset export queued');
});
it('prevents export and review mutations when their independent features are disabled', async () => {
  config = { ...config, reviewEnabled: false, exportEnabled: false };
  await openLearning();
  expect(button('Create dataset export').disabled).toBe(true);
  expect(host.textContent).toContain('Review is disabled');
  await act(async () => host.querySelector<HTMLButtonElement>('.learning-review-item')!.click());
  expect(button('Approve review').disabled).toBe(true);
  expect(button('Reject review').disabled).toBe(true);
  expect(writes).toHaveLength(0);
});
it('keeps review usable when optional training endpoints are absent', async () => {
  await openLearning();
  expect(host.querySelector('.learning-review-item')).not.toBeNull();
  expect(button('Queue training job').disabled).toBe(true);
  expect(host.querySelector('[role="alert"]')).toBeNull();
});
it('shows readiness reasons and blocks training without a compatible runtime', async () => {
  config = { ...config, trainingEnabled: true }; trainingAvailable = true;
  await openLearning();
  expect(host.textContent).toContain('Training executable is not configured.');
  expect(button('Queue training job').disabled).toBe(true);
});
it('requires a complete dataset and completed parent before explicitly queuing conversion', async () => {
  config = { ...config, trainingEnabled: true }; trainingAvailable = true; trainingReady = true;
  await openLearning();
  expect(button('Queue training job').disabled).toBe(true);
  async function select(id: string, value: string) { await act(async () => { const element = host.querySelector<HTMLSelectElement>(`#${id}`)!; element.value = value; element.dispatchEvent(new Event('change', { bubbles: true })); }); }
  await select('training-dataset', 'dataset'); await select('training-operation', 'CONVERT');
  expect(button('Queue training job').disabled).toBe(true);
  await select('training-parent', 'trained-parent');
  await act(async () => button('Queue training job').click());
  expect(writes.find(write => write.url.endsWith('/training/jobs'))?.body).toEqual({ type: 'CONVERT', datasetId: 'dataset', parentJobId: 'trained-parent' });
  expect(host.textContent).toContain('Training job queued');
  expect(host.textContent).toContain('Candidates are not activated automatically');
});
