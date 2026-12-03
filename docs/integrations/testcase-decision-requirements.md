# Paragraph-based decisions: testcase-automation requirements

Reviewed 5 November 2026 against the current source in `D:/Development/code/testcase-automation`. This is a requirements assessment and proposed improvement sequence. It does not change the consumer, model, prompts, API behavior or runtime settings.

## Primary capability

Given supplied instructions and evidence, make a grounded decision and return the caller's required result. The evidence can be a paragraph, current dialogue turn, conversation history, saved answer choices or a combination. Accurate decisions take priority over fluent explanations.

Keep the existing unified inference API. The caller describes its decision in `input` and optionally `instructions`; it should not have to choose a compare/explain/router public endpoint. An optional response schema constrains output structure. Application validation still checks meaning and allowed actions: a schema cannot establish that a decision is correct.

Long natural-language chat answers remain supported. Machine decisions should request a compact result appropriate to the consumer, without globally reducing chat output length. Long input does not require long output.

## Verified consumer responsibilities

| Consumer | Evidence and decision | Requirements that must be preserved |
|---|---|---|
| Semantic grader in `functional/support/grader.py` | Expected behavior versus actual speech, sometimes with chronological context | Meaning across languages; every required part; negation, quantities, names, dates and refusals; evidence-grounded explanations |
| Completed-outcome grader in the same file | Whether the configured positive or negative outcome was achieved | Distinguish collection, confirmation, pending prerequisites and actual completion; later recovery can supersede an earlier failed attempt; quote actual assistant evidence |
| Router in `functional/support/session_runtime/adaptive_conversation.py` | Current speech, eligible saved answers, prior supplied facts and required outcomes | Choose an allowed answer ID/action; quote a real current question; distinguish requests, confirmations, presence and hold statements; preserve scripted refusals; obey consent/prerequisite gates |
| Factual, identity and subset checks in that runtime | Whether a saved fact, identity answer or exact saved substring answers the current question | No invented facts, changed identity values, substituted phone number for a scripted refusal, or generic consent for an unrelated business decision |
| Transcript semantic grader in `functional/assertion/transcript/semantic_ai/semantic_turn_grader.py` | Supplied expected and actual text | One parseable decision object; complete meaning; ambiguous, contradictory or incomplete evidence must not be marked a successful match |

Some checks need an explicit `wait`/pending outcome rather than a forced yes/no. Preserve the exact existing consumer contract for each call. Model confidence is not a calibrated probability or sufficient proof; retain quote, eligibility and prerequisite validation.

Example: expected “ask for referral number and destination department” versus actual “Please provide your referral number” must fail the missing-department requirement. A differently worded request for both items must pass. “Your identity is verified” and “Please provide your date of birth” establish different stages. Earlier context cannot invent a question that was never asked.

## Current wire contract

`functional/support/llm_client.py`, `_LocalLLMResponsesAPI.create`, posts to `{LOCAL_LLM_BASE_URL}/responses`. Its current payload forwards `model`, `input`, optional `instructions` and `temperature`. It reads `output_text` and usage. The local client's constructor defaults to a 60-second HTTP timeout; the inspected local factory does not pass a different timeout argument.

HMJ AI already supports optional `response_schema`, `max_output_tokens`, `use_knowledge` and `timeout_seconds`. The inspected functional adapter does **not** forward these fields. Merely supplying them to that Python `responses.create` call would not enable them at the Java endpoint today. The existing consumer patch remains unapplied; changes there need their own authorized implementation. Do not silently infer a task type or replace the caller's prompt in HMJ AI to compensate.

Keep `use_knowledge` explicitly false for evidence-only decisions. Since 12 November 2026 the HMJ AI endpoint defaults it to true; omission no longer means supplied-input-only. The supplied scenario should determine these decisions; unrelated shared library facts must not change expected results. Enable knowledge only when the task asks to consult the library. No internet is needed to judge fully supplied evidence. The separately owned adapter is unchanged and needs its own authorized update to forward an explicit false.

## Measured request complexity and time budgets

Static inspection of the saved synthetic fixture file found:

| Fixture | Input characters | Separate instruction characters |
|---|---:|---:|
| Positive semantic grader | 3,410 | 0 |
| Missing requirement grader | 3,379 | 0 |
| Refusal grader | 3,362 | 0 |
| Decomposed grader | 156 | 2,593 |
| Saved-fact router | 10,743 | 0 |
| Refusal router | 10,752 | 0 |
| Spanish/Unicode identification | 113 | 483 |

The current router's fixed instruction string is **10,043 characters**, identical to the fixed prefix in both measured router fixtures after newline normalization. These are character counts, not tokenizer measurements; actual token counts are recorded by the inference runtime.

The driver has a 30-second general selection budget and several 20-second validation budgets. It can launch routing plus factual/identity/subset checks for the same speech snapshot. HMJ AI admits one active generation, so parallel caller tasks can compete or queue; more Java virtual threads do not multiply inference capacity. The HTTP, server and surrounding orchestration deadlines are different limits. A response returned after a driver's deadline is not usable just because its HTTP client would wait longer.

Malformed router JSON can trigger an additional attempt. Generating unnecessary explanations, invalid output and repeated calls adds latency. Prefix reuse helps related requests but is not guaranteed by a system prompt move, and cache-hit timings must remain separate from fresh decisions.

The [1.7B comparison](../smaller-model-evaluation-2026-11-05.md) used these same fixed router instructions. It showed 2/7 correct versus 4B's 5/7. 4B's two long router attempts timed out at the server's 55-second deadline; 1.7B returned wrong answer IDs. Neither result qualifies that model for the full decision workload. The fixed seven tests are representative probes, not comprehensive coverage of every current grader or gate.

## Recommended improvement sequence

1. Expand the reviewed synthetic decision corpus from the consumer tests before optimizing. Cover all required parts, paraphrases, changed facts, negation, scripted refusals, presence/hold speech, chronological recovery, consent, ambiguous input, multilingual equivalents and disallowed answer IDs. Include positive and negative controls. Do not train or evaluate using unapproved real conversations.
2. Benchmark original requests first with correctness, quote validity, schema validity, first-token time, total time, actual tokens, queue delay and deadline outcome. Separate exact replay, reused prefix and empty native prefix. A fast wrong answer fails.
3. Propose a shorter equivalent instruction set, removing duplication while retaining every semantic guard. Compare original and revised prompts against the same corpus. This is a proposed experiment; the current consumer routing and prompts remain unchanged.
4. In an explicitly scoped consumer change, forward optional per-request output/schema controls. Request one compact JSON object with only the fields the existing consumer requires. Keep explanations concise where permitted. Choose output ceilings from observed valid completions; truncation is an error, never a successful partial decision. Preserve long chat generation defaults.
5. Evaluate schema-constrained generation and all final consumer validation together. Schema constraints reduce malformed output; they do not fix unsupported inferences or wrong answer selection. Preserve failure/wait behavior when evidence is insufficient.
6. Evaluate another candidate or a reviewed fine-tuning dataset only against this decision corpus and actual caller budgets. Fine-tuning is a later separate training pipeline, not a result of pasting documents into the knowledge library.

Retain one model invocation for an ordinary standalone request. Any proposal to redesign the consumer's multi-check routing requires separate review and regression coverage; it is not part of this assessment.

## Acceptance criteria

- All required decision controls pass; accuracy includes failures and ambiguity handling, not merely valid JSON.
- Selected action/answer IDs are permitted by the supplied scenario; cited quotes occur in the authorized evidence boundary.
- Numbers, identity, negation, consent and scripted refusal are preserved.
- Correct decisions complete within the caller's actual enclosing deadline, including queueing and required checks. About ten seconds is an optimization target to measure, not a demonstrated guarantee.
- Long chat answers, existing API compatibility, offline policy and consumer validation continue to work.

No model activation, generation benchmark, automation run or external AI call was necessary for this source/documentation review. See [the integration contract](../local-provider-integration.md), [text knowledge](../text-knowledge.md) and [learning architecture](../knowledge-learning-design.md) for the related capabilities and their limits.
