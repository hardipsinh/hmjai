# Optional consumer integration patches

`testcase-automation-output-budget.patch` preserves the optional Python local
client forwarding change and its test that were verified during HMJ AI output
budget testing. At the user's request, these edits were removed from the
testcase-automation working tree and retained here as an unapplied patch.

HMJ AI's native `max_output_tokens` API implementation and its Java tests remain
in this project. The consumer patch is not required for requests that omit
the optional budget. Do not apply it to testcase-automation without a new
explicit user request. Keep local-model implementation and evaluation work in
the HMJ AI project and its existing Design offline Java AI system chat.
