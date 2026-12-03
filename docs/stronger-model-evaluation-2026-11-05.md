# Local 4B and 8B evaluation — 5 November 2026

The 8B model is available in the administrator model picker, but 4B remains the default. Fixing its no-thinking prefix restores valid JSON; the current CPU workstation still misses the long routing caller's deadlines with both models. These observations do not justify switching the default or enabling live calls.

The exact seven synthetic API fixtures are unchanged. Tests use the same embedded CPU profile, 8,000-token context, 4,096 maximum output, 8 generation threads and 24 prompt threads. The Responses API deadline is 55 seconds; ordinary chat's saved deadline is 320 seconds. No source/configuration changes were made to testcase-automation, and no audio, ACS or telephone calls were exercised.

| Observation | 4B Instruct 2507 | 8B Qwen3, thinking disabled |
|---|---:|---:|
| Successful grading fixtures | 4/4 | 4/4 |
| Uncached grading elapsed range | 23.5–36.5 s | 26.4–44.8 s |
| Spanish/Unicode fixture | Correct, 6.656 s | Correct, 12.110 s |
| Long routing fixtures at production deadline | 0/2, both timeout | 0/2, both timeout |
| Actual unchanged consumer routing checks | 0/2, both timeout | 0/2, both timeout |
| Cold native context timing probe | 35.406 s | 34.610 s |
| Prefix reuse timing probe | 25.890 s | 12.938 s |
| Exact answer-cache replay | 62 ms | 47 ms |

Cold means an empty native prompt cache, not an empty OS disk cache. Timing probes retain the same prompt while changing the output ceiling to avoid existing exact cache entries; overrides are recorded. Models generate different-length answers: for the positive grader, 4B emitted 219 tokens, while 8B emitted 69. End-to-end comparisons therefore include both decoding speed and answer verbosity. These are single observations, not percentiles or service-level guarantees.

The 8B Java process snapshot used about 9.49 GiB working set and 5.60 GiB private bytes, including JVM/native state and prior activity. This is not model-only memory or a controlled peak-load benchmark. Evidence: `.local/candidate8B-memory-snapshot.json`.

The initial failed run is preserved separately. b11960's native template formatter returned a bare assistant opener for Qwen3 despite its Jinja no-thinking branch; the model generated reasoning before JSON. The fix inserts the template's empty thinking block before tokenization, preserves Instruct2507 formatting and unsupported-template errors, and invalidates prior exact cache entries through the inference revision. Seven prompt-formatting checks cover real template fixtures and direct native formatting. Output stripping is not used.

Machine-readable results and complete response/timing details:

- `D:/tmp/ta-logs/hmjai-stronger-model-comparison.json`: corrected API fixtures and actual consumer checks.
- `D:/tmp/ta-logs/hmjai-stronger-model-comparison-before-template-fix.json`: historical failure evidence.
- `.local/stronger-model-evaluation.log`: incremental progress and restoration status.

The original model and all saved settings were restored successfully. With an explicitly extended 180-second diagnostic deadline, 8B returned correct answers on both long routing fixtures: 93.782 seconds for saved fact and 33.110 seconds for refusal. The second diagnostic reused the successful first request's prompt prefix; the production-deadline attempts had cancelled and cleared that prefix. Thus the 33-second warm result does not override the two original 55-second failures or establish the unchanged consumer's latency budget. A longer diagnostic deadline is never counted as a production-latency pass. The consumer's 20/30-second driver budgets remain unchanged.
