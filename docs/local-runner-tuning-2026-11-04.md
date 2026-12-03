# Local runner tuning and output budget verification

Full voice-call readiness: **not verified**. Do not enable local calls on the
strength of the short API checks below. No local live call was placed.

## Implemented and deployed

`POST /v1/responses` accepts optional `max_output_tokens`, a positive integer
at most the active Administration maximum. The budget is request-scoped,
participates in context reservation and cache identity, and reaches both
embedded and server inference. Omission preserves the Administration default.
Text truncation remains HTTP 422 `OUTPUT_TRUNCATED`; unfinished output is not
accepted as a completed answer. An optional testcase-automation forwarding
change and test were verified, then removed from that project at the user's
request to keep all HMJ AI work here. They are retained as an unapplied patch
in `docs/integrations/testcase-automation-output-budget.patch`.

Verified through the actual Python local adapter, HTTP endpoint and native model:

| Check | Result | Time | Exact response cache |
|---|---|---:|---|
| Structured JSON with a 64-token request ceiling | Correct | 5.344 s | Miss |
| Deliberately insufficient one-token ceiling | 422 OUTPUT_TRUNCATED | 0.500 s | No successful answer |
| Request without ceiling and unchanged Administration settings | Correct | 3.610 s | Miss |

The short structured request spent 2.262 s in prompt processing and 2.363 s
decoding; queue time was zero. This is a short API test, not call latency.

## Configuration trial

The original 32,000 context / 4,096 output / 8 generation threads / 24 prompt
threads were saved before testing. A trial with 8,192 context and 512 output
kept those thread counts. Both unchanged real routing fixtures still timed out
at the 55-second endpoint deadline. The original settings were restored and
the runtime verified READY. The shared testcase-automation call configuration
was not changed.

Lower output limits do not make an already shorter answer complete faster.
They bound generation, context reservation and failure behavior. The combined
routing task remains both a latency and accuracy blocker.

## Diagnostic prompt experiments

Three shorter combined-router variants were tested outside the application.
They were faster (roughly 9–21 seconds across cold/prefix-reusing requests), but
incorrectly waited on saved-fact/refusal questions. They were not deployed.

Four isolated semantic tasks returned correct uncached responses in 1.328,
1.735, 2.187 and 1.266 seconds: question equivalence, saved-fact selection,
scripted-refusal selection and a missing-question-part check. These results
demonstrate a possible decomposition approach, not full workflow readiness.

A separate guard-plus-matching prototype correctly handled facts, scripted
refusals, repeated factual subsets, holding, identity contradiction,
incompatible branches and Spanish. Its first uncached two-stage case took
15.016 seconds. Later cases include exact cache hits and prefix reuse.
It also incorrectly accepted an incomplete first question and missed a
further-help question. Its transfer-consent case withheld the reply, which is
safe; the original diagnostic harness marked this as a failure because it
expected classification as a question before withholding. Raw results are
retained without rewriting. This prototype is not production code.

## Verification

- HMJ AI `scripts/verify.ps1 -Database -Native`: 125 backend tests passed,
  none skipped; 23 frontend tests passed; TypeScript and production build passed.
- testcase-automation selected policy/reply/language suites plus request-option
  forwarding test: 84 passed, 2 skipped before the optional forwarding edit and
  its test were removed. The original suites had 83 passed, 2 skipped.
- Both repositories passed `git diff --check`.
- HMJ AI was rebuilt and restarted using its managed scripts; original saved
  runtime settings were retained. No database migration was added.

## Next decision

Do not tune limits until an incorrect answer appears to pass. A local-only
task decomposition should derive the full required question parts before the
call, verify each part against actual current speech, then select the unchanged
scripted/profile answer. Retain independent identity, consent, contradiction,
quote-grounding and outcome checks. Test incomplete questions and mixed
acknowledgement-plus-question speech as mandatory negative/positive cases.
Evaluate a stronger model separately if focused tasks remain inaccurate.
Measure cold requests and concurrent application workloads before authorizing
the pending live verification. The 20-second target remains unverified.

Raw synthetic evidence is under `D:/tmp/ta-logs/`:
`local-model-budget-e2e-results.json`,
`local-model-retune-original-router-results.json`,
`local-router-compact-probe-results.json`,
`local-model-isolated-decision-probes.json`,
`local-staged-routing-probe-results.json`, and the
`hmjai-output-budget-*-verification.log` files.
