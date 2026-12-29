# 8. The AI explains reconciliation items; it never decides and never writes

Status: accepted

## Context

An operator looking at a reconciliation item that is not `MATCHED` has to work out why from the report, the ledger and the inbox. The service already has every fact needed. A language model can turn those facts into a short explanation and a list of checks to run, which saves time.

The risks are the usual ones for model output: it can invent causes, it can be wrong with confidence, it costs money on every call, and it may see data it should not. Reconciliation is money-critical, so the model must not be able to change anything.

## Decision

- **Facts first.** A pure builder (`ExplanationFactsBuilder`) collects the facts for one item: status, payment intent id, ledger amounts, provider amounts in the customer's currency and in settlement currency, the deltas, the report period and the inbox events for that payment intent with their status and last error. The model gets exactly these facts, and the response returns them next to the explanation so the operator can check the answer against them.
- **Only ids, amounts, currencies, statuses and timestamps.** No names, emails or card data. The one free-text field is an inbox event's `last_error`, which is cut to 200 characters. Event ids are Stripe's ids, which the operator already sees in the dashboard.
- **Read-only.** The explanation endpoint writes only to its own table (`reconciliation_explanations`). It never changes the ledger, the inbox or the reconciliation items. The prompt tells the model not to suggest editing ledger entries.
- **Strict output.** The answer must be one JSON object with the fields `summary`, `likelyCause` (a fixed enum that includes `UNKNOWN`), `suggestedActions` (1 to 5 items) and `confidence` (`LOW`, `MEDIUM`, `HIGH`). Unknown fields, unknown causes, out-of-range values, a refusal or a cut-off answer are rejected. The endpoint then returns `502 Bad Gateway` with a problem detail and no invented answer. The rejected call is still recorded, because it cost tokens.
- **Model settings for `claude-opus-5-6`.** The model returns `400` for sampling parameters and for a thinking budget or disabled thinking. So the client sends none of `temperature`, `top_p`, `top_k`, and it does not set `thinking`, which leaves thinking adaptive. `output_config.effort` is `low` so that the thinking stays short and the answer fits in `max_tokens` (2000). A test with a local stub server checks the request the client actually sends.
- **Spring AI 2.1.1.** It is the line built on Spring Boot 4.2, as its upgrade notes say, so Spring Boot stays at 4.2.1.
- **Cache.** The key is the item, the model, the facts hash and the prompt version. Changing the facts or the prompt means a new call. Cache hits cost nothing and do not count toward the limit.
- **Daily cap.** `app.ai.daily-limit` (default 50) counts every paid call since midnight UTC. At the limit the endpoint returns `429`.
- **Off by default.** `app.ai.enabled=false` returns `503` with a clear message. The API key comes from `ANTHROPIC_API_KEY` in the environment only. It is never in `application.yml` or in a Compose file.
- **Scope.** The endpoint needs `reconciliation:explain`, which is not implied by `payments:write`, because every call costs money.
- **Observability.** Each call logs item id, model and token counts. Micrometer counters record `payments.ai.explanations` by outcome and `payments.ai.tokens` by direction and model.
- **Tests.** Unit tests cover the facts builder and the parser. Integration tests use a stub `ChatModel` (no network, no key). One test uses a local HTTP stub as the Anthropic endpoint to check the request shape.

## Consequences

- Explanations are advice. An operator still decides, and the facts are shown so the advice can be checked.
- Each call costs money and data leaves the service for Anthropic. The account must allow the 30-day retention that `claude-opus-5-6` requires. With the feature off, nothing is sent.
- The daily cap is checked and then the call is made, so two concurrent requests at the limit can both pass. The overshoot is small and bounded by the number of concurrent requests. A strict limit would need a counter with a lock or a database sequence.
- Changing the prompt does not change old cached answers unless `ExplanationPrompt.VERSION` is bumped. This is intentional, but it has to be remembered.
- The output is not deterministic. The same facts can produce a different wording, so tests check the structure, not the text.
