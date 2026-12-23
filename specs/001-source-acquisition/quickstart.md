# Quickstart: validate source acquisition

## Prerequisites

Follow the [local development setup](../../README.md#local-development). Use synthetic supplier responses and a controlled clock. The [specification](spec.md) owns the expected behavior. The [#189](https://github.com/blockoutproject/blockout/issues/189) scenarios below describe acceptance checks for the corresponding implementation increments. Keep live qualification separate.

**Keep FFVB disabled outside controlled tests.** Use synthetic responses. The [local load checks](#synthetic-ffvb-load) do not establish authorized capacity or live freshness.

Apply the two additive Liquibase changes before starting the new backend. Allow a short schema lock on `collection_target` and locks for the new foreign keys. Check that existing target URLs survive with null scheduling fields. No backfill is required. Start the compatible collector last. Review the FFVB schedule overrides against the backend configuration example. For rollback, revert the collector first, then the backend and keep the additive schema.

Give two synthetic pools separate links and a common division link. Verify that a menu alone cannot establish sharing. Admit each individual calendar alongside discovery and compare both groups, including the official standings. On the next admission only two or more due pools can use the verified common link. Alter one group and check the return to individual reads. Count the HTTP calls to rule out extra comparison requests.

## Boundary evidence

Run `npx nx run collector:test` from the repository root. Use the [disposable integration suite](../002-sporting-data/quickstart.md#collector-to-sporting-boundary) for the collector, generated HTTP client, backend and PostgreSQL boundary.

### Backend admission

With Docker running, check F01 on disposable PostgreSQL from the repository root.

```sh
npm run bundle:contracts
./mvnw -B -ntp -pl apps/backend verify \
  '-Dtest=com.blockout.backend.collection.**.*Test,!**/*IntegrationTest' \
  '-Dit.test=com.blockout.backend.collection.**.*IntegrationTest'
```

In `CollectionAdmissionIntegrationTest`, check the shared FFVB publication before and after a URL change, incomplete role evidence and a reserved sibling. For LNV, check that a free match can supply points during another phase's passage, that a reserved table blocks that read and that a grant cannot cross pools or matches. Compare statement counts within a page and check the detail cursor across pages. In the result tests, verify rejection of misplaced sporting timestamps, retention of the latest ordinal and independent completion of overlapping cycles.

## Discovery and professional adapter checks

Use fixtures with a valid seasonal root, an unrelated round and contradictory context. A qualified root can supply a catalog while the invalid contexts are refused.

### Passage order and publisher selection

Check admission before provider reads and preserve observation order across repeated reads of a shared resource. Verify that each applicable scope gets its own outcome.

Run `FfvbPassageTest` and `CollectorSportingBoundaryIntegrationTest` in the [disposable integration suite](../002-sporting-data/quickstart.md#collector-to-sporting-boundary). Verify one page and no export when all identities are present. Remove the club codes and check one exact results export for all affected groups. Preserve the earlier HTML time for the conditional standings. Verify that a lost acknowledgement cannot cause a second calendar write and that a corrected score keeps the match identity without hiding an unresolved neighbor. For LNV, verify that match-specific attempts precede the final standings refresh and optional documents.

Older collectors can reject FFVB conditional standings or division publications without a round. Release the backend and collector together. Stop the old collector before the new backend admits work, following the [coordinated rollout procedure](../../MAINTAINING.md#verify-the-rollout). The [deployment workflow](../../.github/workflows/deploy.yml) updates the backend first and does not stop the old collector beforehand.

### Fast FFVB check during routine collection

Use a controlled publication change to check that eligible fast work advances alongside routine collection. Hold another binding's catalogue open. For A60, advance the clock through each table deadline. Verify the immediate table grant only on a confirmed change and a fresh ordinary grant for each later check. Repeat at restart and on loss of acknowledgement. No timestamp-only inference, overlapping read or replay is allowed.

### Recently final matches with missing points

Verify that a known final match can fill missing set points while retaining its identity and accepted result.

### Whole-control success during overlapping passages

Complete distinct and overlapping scopes. Verify that partial work cannot be presented as complete coverage.

### Shared publication decoding

Verify reuse in a single passage and a fresh read on a later passage. Cover a failed shared read with retained facts.

Run A07a and A59 in `CollectionAdmissionIntegrationTest` and the new FFVB reader suite with synthetic national, regional and departmental pages. Compare one due pool with four across two admission pages. Check original links, reservations across roles, explicit rounds, team order, leading zeros and each document form. A self-contained page needs no CSV. Remove both club references and require one additional request for a shared matching form. Verify a known fixture with unchanged labels but changed codes, a wrong season, an ambiguous selection and a missing form. Never infer identity from labels or silently request a larger export.

Remove a group marker, redirect to an empty individual calendar, repeat a reference in an unsupported section and truncate an export. Verify that unaffected groups remain usable, partial calendars cannot cause withdrawals and an independently due table survives a calendar failure. Check a correction against the original identity. Resolve conflicting tables and missing tables independently. Do not equate an unreadable table with a qualified empty table. Requalify sharing only after proving the affected boundaries again.

### Source preparation and seasons

Exercise valid qualification, a refused source and a closed season. Verify that closing admission retains accepted sporting reads.

### Professional sources

Use synthetic professional calendar, standings and detail responses. Check that absent or ambiguous documents leave other useful facts available.

## Club and geocoding

Use controlled club and geocoding responses. Check that a stale result cannot replace a newer accepted locality.

## Core scenarios

Cover accepted, stale, refused and partial observations with synthetic calendars and results. Check retained sporting facts through their owning reads.

## Collector partial success and absence

Compare a complete observation with a partial one. Only the complete observation can establish absence within its qualified scope.

### FFVB match documents and published results

Test document eligibility separately from score publication. Keep the accepted score available when the document is missing or unavailable.

## Contract and native validation

Use the [canonical contracts](contracts/README.md) and [repository verification targets](../../README.md#verification). Use a local native client for changed mobile journeys and the [shared accessibility requirements](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity).

### Suivi and Bilan

Compare current controls and recorded scope outcomes with synthetic partial and complete runs. Distinguish an unavailable status from a successful empty result.

### Sources and season activation

Verify refusals for unsuitable sources and confirm that approved source actions respect season state and operator permissions.

## Ordered uncertainty cases

Interrupt an acknowledgement and verify that the collector preserves accepted facts while subsequent work follows backend eligibility.

## Paired collector and backend rehearsal

Run compatible local revisions against a disposable migrated database through the [collector integration suite](../002-sporting-data/quickstart.md#collector-to-sporting-boundary). Verify that the retained match identity, result and set points survive a version switch.

## Provider concurrency and season closure

Exercise independent and overlapping work, then close one season. Verify that eligible work and retained results follow the [collection requirements](spec.md#requirements).

## Explicit cycle interruption

Interrupt a synthetic run and verify that completed facts survive while further work follows the current run's eligibility.

## Operational diagnostics

Review synthetic diagnostic states through the app or test suite. Keep hosted records in private operating documentation.

### Provider selection and routes

Use the [startup settings](../../apps/collector/.env.example). `BLOCKOUT_ACQUISITION_FFVB_ENABLED` defaults to `false` and controls discovery, candidate validation, competitions and club sheets together. LNV and IGN default to enabled. Each corresponding `_PROXY` accepts a fixed HTTP endpoint or stays empty for direct access. Re-enable a provider at startup to resume from current backend work.

Run `ProviderSelectionIntegrationTest` for all eight activation combinations. Check the client count and `collection.family.enabled` for each family. Disabled controls and validation candidates stay unclaimed while recovery sees earlier cycles. In `LoggingIntegrationTest`, verify the five-minute `collection_schedule` events still report demand from the backend, including FFVB.

Use synthetic origins and loopback proxies in `ProviderProxyIntegrationTest`. Exercise all eight direct or proxy combinations for FFVB, LNV and IGN. Include shared and separate gateways, discovery, candidate, calendar, export, club and document requests, both geocoding lookups, redirects, retries and failures without direct fallback. A refused tunnel must leave the generated ingestion client able to reach its local server directly. Verify both sports clients’ headers in `ProviderHttpClientIntegrationTest`. Loopback establishes client behavior. Actual Gluetun routing requires a separate check at the gateway.

In the [Grafana measurements](plan.md#grafana-measurements), reconcile the logical export counter with `collection.provider.exchange` filtered by `provider=ffvb` and `operation=export`, including redirects and retries. A scoped POST shared by four pools counts once. A missing form increments only the unavailable outcome. A club lookup POST does not count as a CSV. Independent entry reads use `operation=current_entry` across redirects and retries.

Compare an origin refusal with a tunnel refusal and a connection failure. Only the origin refusal supplies an origin HTTP status. Have the proxy refuse CONNECT with a 403 or 407 and leave its response body open. Confirm that the client reports the refusal status and releases the connection without waiting for the body. Keep all diagnostics independent of the endpoint names.

### FFVB request budget and rollback

Use a controlled clock and loopback origins. With one shared permit per period, FFVB defaults to one start per second and one every 200 ms during a fast passage. A different shared permit count changes these rates. To test one reader without a burst, set `BLOCKOUT_ACQUISITION_FFVB_CONCURRENCY=1`, set both `BLOCKOUT_ACQUISITION_FFVB_REFRESH_PERIOD` and `BLOCKOUT_ACQUISITION_FFVB_PEAK_PERIOD` to the same interval and leave the minute limit unset.

For a slow loopback replay use one permit, one reader, both FFVB periods set to `14s` and no rolling limit. Repeat with permit waits of `5s` and `45s`. For 25 eligible periodic pages, verify all 25 requests start, at least 14 seconds apart, with no local refusal for a normal refill. Repeat with a required CSV. A scheduled page or export waits for its turn before requesting a permit. Standalone reads, redirects and retries still need a permit within their configured wait. Size this wait for the other readers sharing the budget. The loopback settings do not grant permission to access a provider.

For the rolling trial set `BLOCKOUT_ACQUISITION_FFVB_STARTS_PER_MINUTE=18`, the FFVB refresh period to `3350ms` and allow three readers. Repeat with 15 and `4s`. These settings affect only FFVB. The rolling cap replaces the shared permit count and the ordinary interval bounds the refill even during a fast passage.

With a full reserve, three independent readers can start together. Then a start returns every 3.35 seconds. At most 18 physical requests may start in any rolling minute. The 19th must still wait when saved starts would exceed this cap. Compare with 15 per minute using four-second intervals. With three background requests ready and active work winning all other turns, the third reserved turn can be 15 starts away. With no saved credits this can take 50.25 seconds at 3.35 seconds per start or 60 seconds at four seconds per start. Exercise the 45-second permit expiry separately from a run with sufficient wait. Count these refusals separately from origin responses.

Run `./mvnw -o -B -ntp -pl apps/collector verify` with the local prerequisites. Check the new FFVB budget suite and `ProviderHttpClientIntegrationTest`. Replay identical calendar GETs and export POSTs alongside discovery and club reads, once with ordinary calendars and once with fast calendars. Compare the time to the first accepted result and the last background read at equal coverage. Measure the incremental cost of each required export. Count each redirect and retry in `collection.provider.exchange`. Compare logical reads in `collection.provider.fetch.duration` and measure [integration and public freshness](#compare-coverage-requests-and-freshness) separately.

Return a 429 with a short `Retry-After` on one export. Expect no new FFVB start before expiry, paced recovery at no more than 15 per rolling minute until restart, with no catch-up burst, and independent LNV progress. Repeat with an absolute date and verify a shorter second refusal cannot shorten the pause. Without a usable delay expect a one-minute shared pause and a local refusal without another exchange if the remaining pause exceeds the permit wait.

The pause lives in the collector process. Let it expire before restarting. Restore the previously qualified collector and its settings together.

### Provider schedules and rollback

Review any FFVB overrides against [the example configuration](../../apps/backend/.env.example). Remove the old FFVB hours, stable, quiet, proximity and recent overrides when switching versions. Retain the previous settings with the previous version for rollback.

Use the [backend schedule settings](../../apps/backend/src/main/resources/application.yaml) with a controlled clock. Check A23 at the first opportunity, window edges, a correction, a withdrawal, an unknown start and overlapping matches. An eligible check immediately before H−30 can cover it. For an observation at 14:45:02 verify the next four-minute slot is 14:49. A one-off deadline at 14:49:02 is first eligible at 14:50. Count the extra delay and verify missed ticks do not accumulate. At a minute divisible by five, FFVB receives one evaluation and F13 one normal report per provider. Exercise independent scheduling while the other provider is paused.

LNV keeps its existing five-minute grid, phase windows, individual detail reads and local quiet hours. Include a zone with a clock change, a quiet interval crossing midnight and an explicit manual request. Preserve prior configuration for rollback. Rehearse restoring a compatible collector and backend pair with the existing rollout procedure.

### Compare coverage, requests and freshness

Run `CompetitionSchedulePropertiesTest` and `CollectionCadenceTest` with the backend suite. Compare identical fixtures and admission opportunities. Exercise the six-hour FFVB discovery sweep, an empty link, an eligible pool without a reliable start, concurrent seasons, manual work and repeated worker saturation. Verify independent LNV behavior.

Replay A62 on loopback with the new publication and concurrency tests in the [paired rehearsal](#paired-collector-and-backend-rehearsal). Compare a single wave immediately after a scan with sustained demand. For 100 results, 25 self-contained shared pages cost 25 initial requests. If every page needs a distinct export the count is 50. For separate pages the counts are 100 and 200. Add any separate table reads, rechecks, discovery, club traffic, redirects and retries. Count physical requests once at the peer and reconcile failures separately. Verify equal eligible coverage before comparing costs.

For [SC-011](spec.md#measurable-outcomes), timestamp each fixture change at its source, first verified read, backend acceptance and first public read. Time scores and official tables independently, including corrections. Count changes accepted within five minutes over all eligible published changes whose five-minute window elapsed. Include misses, list still-open windows separately and show the sample size. Report the median and 95th percentile of observed delays alongside outstanding work. For a live source with no publication clock, report the last negative to first positive observation interval and leave exact source latency unknown. Track notification delivery only where independently observed.

Check the [observed control counts and calendar reads](../003-shared-quality/contracts/README.md#sporting-diagnostics) separately. Use the deployed backend settings to verify intervals and time zones. Compare collector `collection_schedule` skips and saturation with backend `collection.admission.duration` and collector `collection.provider.exchange` counts. Match the provider and window before interpreting totals. Exchanges include retries and redirects.

### Synthetic FFVB load

Run `FfvbPublicationIntegrationTest` and `FfvbLoadTest` with the collector checks above. The loopback test holds one response and exercises calendar parsing, shared exports and handoff of 100 scores and 100 standings at an accelerated interval. It counts 25 or 100 calendar requests, plus exactly 25 or 100 exports when every page requires one. Elapsed time runs from fixture availability to receipt of the required HTML or CSV response. The test verifies handoff separately.

In the long-pause loopback case, the current entry returns one 429 with a two-minute wait. The 25 shared pages that follow produce 25 local permit refusals, no further HTTP exchanges and 200 affected roles (100 calendars and 100 tables). Keep these three counts separate. A periodic page that never started emits no failure observation. Its calendar and table remain due. An explicit import still reports unavailable coverage.

The separate 30-minute model uses the production priority and pacing rules with instantaneous transfers. Across two seasons, 100 new scores arrive every four minutes from minute zero. Tables follow four minutes later. Each calendar requires one export for scores. Each delayed page can still supply all previous changes. Four discovery requests join each wave. Start with three credits, 18 starts per rolling minute and a 3.35-second refill. Attempt 90 returns a 429 with a two-minute pause. Recovery permits 15 per minute without a burst.

The model keeps all pending reads eligible through the pause. It omits local permit refusals and backend readmission, so recovery may look faster than in a running collector. In the paired rehearsal, start with four verified tables due at the last post-final check. Return a 429 with a two-minute wait on the first, longer than the permit timeout. Check that the other three have no new attempt, keep their publication evidence and are eligible at the first opportunity after the pause. Confirm one paced start at a time, no change to the previous public data during the pause and no invented read of the first table. Verify the same behavior for a calendar. A redirect or retry refusal after an exchange remains an attempted read.

| Pages per wave | Starts (HTML + CSV + discovery + 429) | Scores within 5 min | Tables within 5 min | Pending scores / tables at 30 min |
| -------------- | ------------------------------------- | ------------------- | ------------------- | --------------------------------- |
| 25 shared      | 393 (180 + 180 + 32 + 1)              | 692/700             | 592/600             | 48/800 · 48/700                   |
| 100 separate   | 438 (203 + 202 + 32 + 1)              | 227/700             | 192/600             | 184/800 · 180/700                 |

The five-minute columns count the last required request start from each fact's own availability. They include misses and exclude the last 100 scores and 100 tables whose windows remain open. Pending totals include all windows. The test reports median and p95 delays for reached changes and outstanding counts separately for national, regional and departmental pools (32, 32 and 36 per wave). Actual transfers, worker occupancy, admission, repeated corrections that overwrite earlier ones, acceptance, display and notification can change the outcome. Use the paired rehearsal and separately authorized observations to evaluate SC-011.

### Grafana verification

Run `FfvbAdmissionMetricsTest` and check a periodic selection that spans several pages. For each level and role compare available and reserved counts separately. Divide the increase in the due summary sum by the increase in sample count over the same period for mean demand per evaluation. Ten identical observations of one overdue role give a mean of one. Use the timer maximum for the worst observed delay. A group with zero due roles has no new delay sample. A poll without an evaluation supplies neither signal.

Use `ProviderHttpClientIntegrationTest` to check a local refusal on each provider. Expect `permit_refused` on its logical fetch and no extra exchange. Check that a stopped worker reports `cancelled` without submitting a source outage. Verify that a failed export reports the safe reason only for dependent calendars, that unrelated standings remain usable and that malformed IGN data stays distinct from a valid empty result. Check the discovery summary for one safe cause and its removal on recovery.

Compare the age of successful checks and the count with missing timestamps against unresolved standings. A local permit refusal increments the refused timer without an exchange. An HTTP 429 increments the throttling counter and the exchange counter for that status. Compare both series over the same window.

Use the existing collection dashboards and registry. Check a synthetic wave, a missing table and a 429 against the [measurement definitions](plan.md#grafana-measurements). Reconcile counts with the loopback peer and accepted observations. During a 429 pause, verify that one overdue table across ten polls remains one pending need with increasing age while LNV continues. An operator pause blocks new admission. A successful identical table check refreshes verification age only. A timeout does not. Confirm that disabled work, zero demand and missing telemetry remain distinguishable. Use existing series and logs before adding a measurement. Keep dashboard references and operational samples private.

Before promotion, maintainers should compare equivalent preproduction periods by provider, local time, match activity and eligible population, with unchanged routes and budgets. Record coverage, actual requests and bytes, admission statement counts and latency, database and process CPU and memory, permit waits, failures, saturation, skipped work and score and points delays. Compare late corrections against independently timed publications where available. Mark unknown publication times as unknown. Investigate lost coverage or slower corrections before promotion and restore the compatible previous configuration if the trade-off is unacceptable. Keep operational evidence private.

### Admission timing

Check controlled first and subsequent opportunities, including a refused admission. Compare [target selection and transaction completion](plan.md#admission-timing) on disposable PostgreSQL with the same numbers of organizers, pools, matches and due targets.

### Publication read qualification

Exercise partial and failed responses, identical and changed tables, and an export that postdates the HTML score. Verify the original read order, per-pool submission limits and latest verified values. Reject any supposed gain from skipping identity checks or losing coverage.

### Scheduling fairness and load

With a controlled clock, make an active read two minutes late on a four-minute interval and a monitoring read 30 minutes late on an hourly interval. Both have relative delay 0.5. Expect the active read on an ordinary tie and the oldest due background read on a fifth start. Check larger relative delays, no waiting background work, redirected reads, a refused permit and a paused provider. Measure missed deadlines under sustained load without relaxing the shared budget.

## Bounded initial reconstruction

Check initial acquisition with synthetic historical fixtures and verify announcement behavior through the [transition specification](../014-v1-v2-transition/spec.md).
