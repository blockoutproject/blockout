# Quickstart: validate source acquisition

## Prerequisites

Follow the [local development setup](../../README.md#local-development). Use synthetic supplier responses and a controlled clock. The [specification](spec.md) owns the expected behavior. The [#189](https://github.com/blockoutproject/blockout/issues/189) scenarios below describe acceptance checks for the corresponding implementation increments. Keep live qualification separate.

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

Use `FfvbPublicationLatencyIntegrationTest` and `CollectorSportingBoundaryIntegrationTest` in the [disposable integration suite](../002-sporting-data/quickstart.md#collector-to-sporting-boundary). Count one self-contained FFVB page and no export for a changed result with a qualified table outside its ordinary schedule. Repeat with a necessary export and check the table's earlier time. Check the public result, points and standings. For LNV, verify that match-specific attempts precede the final standings refresh and optional documents.

Older collectors can reject FFVB conditional standings or division publications without a round. Release the backend and collector together. Stop the old collector before the new backend admits work, following the [coordinated rollout procedure](../../MAINTAINING.md#verify-the-rollout). The [deployment workflow](../../.github/workflows/deploy.yml) updates the backend first and does not stop the old collector beforehand.

### Fast FFVB check during routine collection

Use a controlled publication change to check that eligible fast work advances alongside routine collection. Hold another binding's catalogue open. For A60, advance the clock through each table deadline. Verify the immediate table grant only on a confirmed change and a fresh ordinary grant for each later check. Repeat at restart and on loss of acknowledgement. No timestamp-only inference, overlapping read or replay is allowed.

### Recently final matches with missing points

Verify that a known final match can fill missing set points while retaining its identity and accepted result.

### Whole-control success during overlapping passages

Complete distinct and overlapping scopes. Verify that partial work cannot be presented as complete coverage.

### Shared publication decoding

Verify reuse in a single passage and a fresh read on a later passage. Cover a failed shared read with retained facts.

Run A07a and A59 in `CollectionAdmissionIntegrationTest` and `FfvbObservationReaderIntegrationTest` with synthetic national, regional and departmental pages. Compare one due pool with four across two admission pages. Check original links, reservations across roles, explicit rounds, team order, leading zeros and each document form. A self-contained page needs no CSV. Remove both club references and require one additional request for a shared matching form. Verify a known fixture with unchanged labels but changed codes, a wrong season, an ambiguous selection and a missing form. Never infer identity from labels or silently request a larger export.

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

Set `BLOCKOUT_ACQUISITION_FFVB_ENABLED`, `BLOCKOUT_ACQUISITION_LNV_ENABLED` or `BLOCKOUT_ACQUISITION_IGN_ENABLED` to `false` and restart the collector. All default to `true`. FFVB includes club sheets. IGN owns geocoding. Each matching `_PROXY` setting accepts a fixed HTTP endpoint or stays empty for direct access. A disabled provider neither schedules discovery nor requests new cycles. Reconciliation of earlier cycles continues. Re-enable the provider at startup to resume from current backend work.

Run `ProviderSelectionIntegrationTest` with each provider disabled and with all disabled. Check `collection.family.enabled` for the four families (one for a configured reader, zero otherwise). Compare with `collection_schedule` in `LoggingIntegrationTest`. These events still count active backend controls every five minutes even for a locally disabled provider.

Capture requests on loopback with the [collector settings](../../apps/collector/.env.example). Expect one `User-Agent` per request. Check `blockout` on FFVB discovery, pages and export POSTs, and the native client value on LNV pages and document POSTs. Override the identities independently and verify that IGN and backend requests remain unchanged. Reject empty FFVB identification, control characters and outer spaces at startup.

Use synthetic origins and a loopback proxy in `ProviderProxyIntegrationTest`. Exercise all eight direct/proxy combinations of FFVB, LNV and IGN. Include a shared gateway and separate gateways. Verify current entries, menus, forms, redirects, retries, club sheets, documents and both geocoding lookups. Test an unreachable proxy and check the origin sees no direct fallback. After a refused tunnel, check that the generated ingestion client still reaches its local server directly. Loopback establishes client behavior. Actual Gluetun routing requires a separately authorized check at the gateway.

Compare an origin refusal with a tunnel refusal and a connection failure. Only the origin refusal supplies an origin HTTP status. Have the proxy refuse CONNECT with a 403 or 407 and leave its response body open. Confirm that the client reports the refusal status and releases the connection without waiting for the body. Keep all diagnostics independent of the endpoint names.

### FFVB request budget and rollback

Use one collector with loopback origins only. Leave the shared permit count, LNV and IGN settings alone. The following [FFVB overrides](../../apps/collector/.env.example) reproduce the trial. Neither rate is a provider guarantee.

```sh
BLOCKOUT_ACQUISITION_FFVB_STARTS_PER_MINUTE=18
BLOCKOUT_ACQUISITION_FFVB_ORDINARY_REFRESH_PERIOD=3350ms
BLOCKOUT_ACQUISITION_FFVB_REFRESH_PERIOD=3350ms
BLOCKOUT_ACQUISITION_FFVB_PERMIT_TIMEOUT=45s
```

With a full reserve, three independent readers can start together. Then a start returns every 3.35 seconds. At most 18 physical requests may start in any rolling minute. The 19th must still wait when saved starts would exceed this cap. Compare with 15 per minute using four-second intervals. With three background requests ready and active work winning all other turns, the third reserved turn can be 15 starts away. With no saved credits this can take 50.25 seconds at 3.35 seconds per start or 60 seconds at four seconds per start. Exercise the 45-second permit expiry separately from a run with sufficient wait. Count these refusals separately from origin responses.

Run `./mvnw -o -B -ntp -pl apps/collector verify` with the local prerequisites. Check `FfvbRequestBudgetTest` and `ProviderHttpClientIntegrationTest`. Replay identical calendar GETs and export POSTs alongside discovery and club reads, once with ordinary calendars and once with fast calendars. Compare the time to the first accepted result and the last background read at equal coverage. Measure the incremental cost of each required export. Count each redirect and retry in `collection.provider.exchange`. Compare logical reads in `collection.provider.fetch.duration` and measure [integration and public freshness](#compare-coverage-requests-and-freshness) separately.

Return a 429 with a short `Retry-After` on one export. Expect no new FFVB start before expiry, paced recovery at no more than 15 per rolling minute until restart, with no catch-up burst, and independent LNV progress. Repeat with an absolute date and verify a shorter second refusal cannot shorten the pause. Without a usable delay expect a one-minute shared pause and a local refusal without another exchange if the remaining pause exceeds the permit wait.

The pause lives in the collector process. Let it expire before restarting. Restore the four previous FFVB settings, removing overrides previously absent, and restart the collector. To roll back the code, restore the previous collector image. No schema or schedule change is needed.

### Provider schedules and rollback

Use the [backend schedule settings](../../apps/backend/src/main/resources/application.yaml) with a controlled clock. Check A23 at the first opportunity, window edges, a correction, a withdrawal, an unknown start and overlapping matches. An eligible check immediately before H−30 can cover it. For an observation at 14:45:02 verify the next four-minute slot is 14:49. A one-off deadline at 14:49:02 is first eligible at 14:50. Count the extra delay and verify missed ticks do not accumulate. At a minute divisible by five, FFVB receives one evaluation and F13 one normal report per provider. Exercise independent scheduling while the other provider is paused.

LNV keeps its existing five-minute grid, phase windows, individual detail reads and local quiet hours. Include a zone with a clock change, a quiet interval crossing midnight and an explicit manual request. Preserve prior configuration for rollback. Rehearse restoring a compatible collector and backend pair with the existing rollout procedure.

### Compare coverage, requests and freshness

Run `CompetitionSchedulePropertiesTest` and `CollectionCadenceTest` with the backend suite. Compare identical fixtures and admission opportunities. Exercise the six-hour FFVB discovery sweep, an empty link, an eligible pool without a reliable start, concurrent seasons, manual work and repeated worker saturation. Verify independent LNV behavior.

Replay A62 on loopback with `FfvbPublicationLatencyIntegrationTest` and `FfvbUrgentOverlapIntegrationTest` in the [paired rehearsal](#paired-collector-and-backend-rehearsal). Compare a single wave immediately after a scan with sustained demand. For 100 results, 25 self-contained shared pages cost 25 initial requests. If every page needs a distinct export the count is 50. For separate pages the counts are 100 and 200. Add any separate table reads, rechecks, discovery, club traffic, redirects and retries. Count physical requests once at the peer and reconcile failures separately. Verify equal eligible coverage before comparing costs.

For [SC-011](spec.md#measurable-outcomes), timestamp each fixture change at its source, first verified read, backend acceptance and first public read. Time scores and official tables independently, including corrections. Count changes accepted within five minutes over all eligible published changes whose five-minute window elapsed. Include misses, list still-open windows separately and show the sample size. Report the median and 95th percentile of observed delays alongside outstanding work. For a live source with no publication clock, report the last negative to first positive observation interval and leave exact source latency unknown. Track notification delivery only where independently observed.

Check the [observed control counts and calendar reads](../003-shared-quality/contracts/README.md#sporting-diagnostics) separately. Use the deployed backend settings to verify intervals and time zones. Compare collector `collection_schedule` skips and saturation with backend `collection.admission.duration` and collector `collection.provider.exchange` counts. Match the provider and window before interpreting totals. Exchanges include retries and redirects.

### Grafana verification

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
